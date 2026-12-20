package com.hipatiya.examples.stock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.RollbackException;
import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Phaser;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * 10 items in stock, 20 buyers, one item each. The only correct outcome is 10 orders, 10 rejections and 0 in stock.
 *
 * <p>The buyers are held back until all of them have read the product, so every run takes the worst case and the
 * counts never change.
 */
@Timeout(60)
class StockTest {

  private static final Long ID = 1L;
  private static final Long OTHER_ID = 2L;
  private static final int STOCK = 10;
  private static final int BUYERS = 20;
  private static final Pricing NO_PRICING = (productId, quantity) -> {};

  private static Database db;
  private static ExecutorService threads;

  @BeforeAll
  static void start() {
    db = new Database();
    threads = Executors.newFixedThreadPool(BUYERS);
    System.out.println(
        "Hibernate "
            + org.hibernate.Version.getVersionString()
            + ", "
            + db.call(em -> em.createNativeQuery("select version()").getSingleResult()));
  }

  @AfterAll
  static void stop() throws IOException {
    threads.shutdownNow();
    db.close();
  }

  @BeforeEach
  void tenInStock() {
    db.run(
        em -> {
          em.createNativeQuery("truncate table product, unversionedproduct").executeUpdate();
          em.persist(new Product(ID, STOCK));
          em.persist(new Product(OTHER_ID, STOCK));
          em.persist(new UnversionedProduct(ID, STOCK));
        });
    db.sql.clear();
  }

  // --- 20 buyers at once

  @Test
  void unprotectedSellsTwentyAndTakesOneOutOfStock() throws Exception {
    Pricing everyoneHasRead = waitForAll();
    Result result = twentyBuyers(() -> db.run(em -> new Orders(em, everyoneHasRead).buyUnprotected(ID, 1)));
    int stock = db.call(em -> em.find(UnversionedProduct.class, ID).getStock());
    report("unprotected", result, stock);
    assertEquals(new Result(20, 0, 0), result);
    assertEquals(9, stock);
  }

  @Test
  void versionWithoutRetrySellsOne() throws Exception {
    Pricing everyoneHasRead = waitForAll();
    Result result = twentyBuyers(() -> db.run(em -> new Orders(em, everyoneHasRead).buyWithVersion(ID, 1)));
    report("version, no retry", result, stockInDatabase());
    assertEquals(new Result(1, 0, 19), result);
    assertEquals(9, stockInDatabase());
  }

  @Test
  void versionWithThreeAttemptsSellsThree() throws Exception {
    Result result = twentyBuyersWithRetry(3);
    assertEquals(new Result(3, 0, 17), result);
    assertEquals(7, stockInDatabase());
  }

  @Test
  void versionWithEnoughAttemptsSellsTenButReads165Times() throws Exception {
    Result result = twentyBuyersWithRetry(Integer.MAX_VALUE);
    assertEquals(new Result(10, 10, 0), result);
    assertEquals(0, stockInDatabase());
  }

  @Test
  void lockSellsTen() throws Exception {
    Pricing everyoneIsReady = waitForAll();
    Result result = twentyBuyers(() -> db.run(em -> new Orders(em, everyoneIsReady).buyWithLock(ID, 1)));
    List<String> sql = List.copyOf(db.sql);
    report("lock", result, stockInDatabase());
    assertEquals(new Result(10, 10, 0), result);
    assertEquals(0, stockInDatabase());
    assertEquals(30, sql.size());
  }

  @Test
  void conditionalUpdateSellsTen() throws Exception {
    Pricing everyoneIsReady = waitForAll();
    Result result =
        twentyBuyers(() -> db.run(em -> new Orders(em, everyoneIsReady).buyWithConditionalUpdate(ID, 1)));
    List<String> sql = List.copyOf(db.sql);
    report("conditional update", result, stockInDatabase());
    assertEquals(new Result(10, 10, 0), result);
    assertEquals(0, stockInDatabase());
    assertEquals(20, sql.size());
  }

  // --- what the conditional update does while another transaction holds the row

  @Test
  void conditionalUpdateWaitsAndChecksTheStockAgain() throws Exception {
    Future<Boolean> second;
    EntityManager first = db.factory.createEntityManager();
    try {
      first.getTransaction().begin();
      new Orders(first, NO_PRICING).buyWithConditionalUpdate(ID, STOCK);
      second = threads.submit(() -> sold(() -> db.run(em -> new Orders(em, NO_PRICING).buyWithConditionalUpdate(ID, 1))));
      waitUntilBlocked();
      first.getTransaction().commit();
    } finally {
      close(first);
    }
    assertEquals(false, second.get(10, TimeUnit.SECONDS));
    assertEquals(0, stockInDatabase());
  }

  // --- retrying

  @Test
  void theConflictArrivesAtCommitNotInsideTheMethod() {
    boolean[] methodReturned = {false};
    PersistenceException e =
        assertThrows(
            PersistenceException.class,
            () ->
                db.run(
                    em -> {
                      new Orders(em, (id, quantity) -> someoneElseBuys(3)).buyWithVersion(ID, 1);
                      methodReturned[0] = true;
                    }));
    assertTrue(RetryingCheckout.isVersionConflict(e));
    assertTrue(methodReturned[0]);
    assertEquals(7, stockInDatabase());
  }

  /** commit() returns without an error, but the transaction was rolled back and nothing is stored. */
  @Test
  void retryInTheSameTransactionIsRolledBackSilently() {
    EntityManager em = db.factory.createEntityManager();
    try {
      conflictThenTryAgain(em);
      em.getTransaction().commit();
    } finally {
      close(em);
    }
    assertEquals(7, stockInDatabase());
  }

  @Test
  void retryInTheSameTransactionFailsLoudlyWithJpaCompliance() {
    EntityManagerFactory factory = db.factoryWith(Map.of("hibernate.jpa.compliance.transaction", "true"));
    EntityManager em = factory.createEntityManager();
    try {
      conflictThenTryAgain(em);
      assertThrows(RollbackException.class, () -> em.getTransaction().commit());
    } finally {
      close(em);
      factory.close();
    }
    assertEquals(7, stockInDatabase());
  }

  /** Leaves the transaction open after a second attempt with the same EntityManager. */
  private static void conflictThenTryAgain(EntityManager em) {
    em.getTransaction().begin();
    Product product = em.find(Product.class, ID);
    someoneElseBuys(3);
    product.decreaseStock(1);
    assertTrue(RetryingCheckout.isVersionConflict(assertThrows(PersistenceException.class, em::flush)));

    Product again = em.find(Product.class, ID);
    assertSame(product, again);
    assertEquals(9, again.getStock()); // neither the 7 in the table nor the 10 we started with
    again.decreaseStock(1);
    assertTrue(em.getTransaction().getRollbackOnly());
  }

  @Test
  void sameEntityManagerInANewTransaction() {
    EntityManager em = db.factory.createEntityManager();
    try {
      em.getTransaction().begin();
      Product product = em.find(Product.class, ID);
      someoneElseBuys(3);
      product.decreaseStock(1);
      assertThrows(PersistenceException.class, () -> em.getTransaction().commit());
      if (em.getTransaction().isActive()) {
        em.getTransaction().rollback();
      }

      em.getTransaction().begin();
      Product again = em.find(Product.class, ID);
      assertEquals(7, again.getStock());
      em.getTransaction().rollback();
    } finally {
      close(em);
    }
  }

  // --- mixing the two

  @Test
  void updateWithoutTheVersionIsOverwrittenByAnEntityWriter() {
    db.run(
        em -> {
          Product product = em.find(Product.class, ID);
          assertEquals(1, updateStock("update Product p set p.stock = p.stock - 3 where p.id = :id and p.stock >= 3"));
          product.decreaseStock(1);
        });
    print("mixed");
    // 10 - 3 - 1 should be 6; the three items that were sold are back in stock
    assertEquals(9, stockInDatabase());
  }

  @Test
  void updateThatIncreasesTheVersionIsNoticed() {
    for (String update :
        List.of(
            "update Product p set p.stock = p.stock - 3, p.version = p.version + 1 where p.id = :id and p.stock >= 3",
            "update versioned Product p set p.stock = p.stock - 3 where p.id = :id and p.stock >= 3")) {
      tenInStock();
      PersistenceException e =
          assertThrows(
              PersistenceException.class,
              () ->
                  db.run(
                      em -> {
                        Product product = em.find(Product.class, ID);
                        updateStock(update);
                        product.decreaseStock(1);
                      }));
      print("versioned");
      assertTrue(RetryingCheckout.isVersionConflict(e));
      assertEquals(7, stockInDatabase());
    }
  }

  // --- two products in one order

  @Test
  void twoOrdersThatTakeTheSameProductsInOppositeOrderDeadlock() throws Exception {
    CyclicBarrier bothHoldOne = new CyclicBarrier(2);
    List<Future<String>> orders = new ArrayList<>();
    for (Long[] basket : List.of(new Long[] {ID, OTHER_ID}, new Long[] {OTHER_ID, ID})) {
      orders.add(
          threads.submit(
              () -> {
                try {
                  db.run(
                      em -> {
                        Orders order = new Orders(em, NO_PRICING);
                        order.buyWithConditionalUpdate(basket[0], 1);
                        await(bothHoldOne);
                        order.buyWithConditionalUpdate(basket[1], 1);
                      });
                  return "sold";
                } catch (PersistenceException e) {
                  return sqlState(e);
                }
              }));
    }
    List<String> outcomes = new ArrayList<>();
    for (Future<String> order : orders) {
      outcomes.add(order.get(30, TimeUnit.SECONDS));
    }
    outcomes.sort(null);
    assertEquals(List.of("40P01", "sold"), outcomes);
    assertEquals(9, stockInDatabase());
  }

  /** With only @Version the rows are locked when the changes are written, so opposite orders deadlock here too. */
  @Test
  void versionedOrdersInOppositeOrderDeadlockToo() throws Exception {
    CyclicBarrier bothHoldOne = new CyclicBarrier(2);
    List<Future<String>> orders = new ArrayList<>();
    for (Long[] basket : List.of(new Long[] {ID, OTHER_ID}, new Long[] {OTHER_ID, ID})) {
      orders.add(
          threads.submit(
              () -> {
                try {
                  db.run(
                      em -> {
                        em.find(Product.class, basket[0]).decreaseStock(1);
                        em.flush();
                        await(bothHoldOne);
                        em.find(Product.class, basket[1]).decreaseStock(1);
                      });
                  return "sold";
                } catch (PersistenceException e) {
                  return sqlState(e);
                }
              }));
    }
    List<String> outcomes = new ArrayList<>();
    for (Future<String> order : orders) {
      outcomes.add(order.get(30, TimeUnit.SECONDS));
    }
    outcomes.sort(null);
    assertEquals(List.of("40P01", "sold"), outcomes);
  }

  @Test
  void aProductLoadedBeforeTheConditionalUpdateKeepsTheOldStock() {
    db.run(
        em -> {
          Product product = em.find(Product.class, ID);
          new Orders(em, NO_PRICING).buyWithConditionalUpdate(ID, 3);
          assertEquals(10, product.getStock());
          assertSame(product, em.find(Product.class, ID));
          em.refresh(product);
          assertEquals(7, product.getStock());
        });
  }

  // --- helpers

  record Result(int sold, int outOfStock, int conflicts) {}

  private static Result twentyBuyers(Runnable buy) throws Exception {
    List<Future<String>> buyers = new ArrayList<>();
    for (int i = 0; i < BUYERS; i++) {
      buyers.add(
          threads.submit(
              () -> {
                try {
                  buy.run();
                  return "sold";
                } catch (OutOfStockException e) {
                  return "out of stock";
                } catch (PersistenceException e) {
                  if (RetryingCheckout.isVersionConflict(e)) {
                    return "conflict";
                  }
                  throw e;
                }
              }));
    }
    int sold = 0;
    int outOfStock = 0;
    int conflicts = 0;
    for (Future<String> buyer : buyers) {
      switch (buyer.get(30, TimeUnit.SECONDS)) {
        case "sold" -> sold++;
        case "out of stock" -> outOfStock++;
        default -> conflicts++;
      }
    }
    return new Result(sold, outOfStock, conflicts);
  }

  /** In every round, all the buyers who are still trying read the product before any of them writes. */
  private static Result twentyBuyersWithRetry(int maxAttempts) throws Exception {
    Phaser round = new Phaser(BUYERS);
    AtomicInteger reads = new AtomicInteger();
    Pricing everyoneHasRead =
        (productId, quantity) -> {
          reads.incrementAndGet();
          round.arriveAndAwaitAdvance();
        };
    Result result =
        twentyBuyers(
            () -> {
              try {
                new RetryingCheckout(db.factory, everyoneHasRead, maxAttempts).buy(ID, 1);
              } finally {
                round.arriveAndDeregister();
              }
            });
    report("version, " + (maxAttempts == Integer.MAX_VALUE ? "unlimited" : maxAttempts) + " attempts, "
        + reads + " reads", result, stockInDatabase());
    assertEquals(maxAttempts == Integer.MAX_VALUE ? 165 : 57, reads.get());
    return result;
  }

  private static Pricing waitForAll() {
    CyclicBarrier barrier = new CyclicBarrier(BUYERS);
    return (productId, quantity) -> await(barrier);
  }

  private static void await(CyclicBarrier barrier) {
    try {
      barrier.await(30, TimeUnit.SECONDS);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static boolean sold(Runnable buy) {
    try {
      buy.run();
      return true;
    } catch (OutOfStockException e) {
      return false;
    }
  }

  private static void someoneElseBuys(int quantity) {
    db.run(em -> new Orders(em, NO_PRICING).buyWithVersion(ID, quantity));
  }

  /** Runs in its own transaction and returns the number of rows it changed. */
  private static int updateStock(String jpql) {
    return db.call(em -> em.createQuery(jpql).setParameter("id", ID).executeUpdate());
  }

  private static int stockInDatabase() {
    return db.call(em -> em.find(Product.class, ID).getStock());
  }

  private static String sqlState(Throwable e) {
    while (e != null && !(e instanceof SQLException)) {
      e = e.getCause();
    }
    return e == null ? "no SQLException" : ((SQLException) e).getSQLState();
  }

  private static void close(EntityManager em) {
    if (em.getTransaction().isActive()) {
      em.getTransaction().rollback();
    }
    em.close();
  }

  private static void waitUntilBlocked() throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (System.nanoTime() < deadline) {
      Number waiting =
          db.call(
              em ->
                  (Number)
                      em.createNativeQuery(
                              "select count(*) from pg_stat_activity"
                                  + " where datname = current_database() and wait_event_type = 'Lock'")
                          .getSingleResult());
      if (waiting.intValue() > 0) {
        return;
      }
      Thread.sleep(20);
    }
    throw new AssertionError("the second order never waited for the row");
  }

  private static void report(String title, Result result, int stock) {
    System.out.println("RESULT " + title + ": " + result + ", stock=" + stock);
    db.sql.stream().distinct().forEach(statement -> System.out.println("[" + title + "] " + statement));
  }

  private static void print(String title) {
    db.sql.forEach(statement -> System.out.println("[" + title + "] " + statement));
  }
}
