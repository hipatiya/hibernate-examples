package com.hipatiya.examples.orders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceException;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.hibernate.SessionFactory;
import org.hibernate.Version;
import org.hibernate.loader.MultipleBagFetchException;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 1000 orders, each with its own customer, 5 order lines and 2 shipments. The screen shows the newest 20. Every test
 * counts the queries Hibernate sends and the rows it reads.
 */
class OrderListTest {

  private static final int ORDERS = 1000;
  private static final int PAGE = 20;
  private static final int LINES = 5;
  private static final int SHIPMENTS = 2;

  /** Hibernate 7.4 cuts the page in SQL even when a collection is join fetched. 5.6 and 6.6 do it in memory. */
  private static final boolean PAGES_IN_SQL = Version.getVersionString().startsWith("7.");

  private static Database db;
  private static EntityManagerFactory plain;
  private static EntityManagerFactory batched;

  @BeforeAll
  static void start() {
    db = new Database();
    plain = db.factory(Map.of("hibernate.hbm2ddl.auto", "create"));
    batched =
        db.factory(Map.of("hibernate.default_batch_fetch_size", PAGE, "hibernate.generate_statistics", true));
    Database.run(
        plain,
        em -> {
          for (long id = 1; id <= ORDERS; id++) {
            Customer customer = new Customer(id, "Customer " + id);
            em.persist(customer);
            Order order = new Order(id, customer);
            for (int i = 0; i < LINES; i++) {
              order.addLine(new OrderLine(id * 10 + i, order, "Product " + i, 100));
            }
            for (int i = 0; i < SHIPMENTS; i++) {
              order.addShipment(new Shipment(id * 10 + i, order));
            }
            em.persist(order);
          }
        });
    System.out.println("Hibernate " + Version.getVersionString());
  }

  @AfterAll
  static void stop() throws IOException {
    batched.close();
    plain.close();
    db.close();
  }

  @Test
  void thePlainListSends41Queries() {
    Measured<OrderRow> list = measure("plain", plain, em -> OrderList.render(new OrderList(em).plain(PAGE)));

    assertPage(list);
    assertEquals(1 + PAGE + PAGE, list.queries); // the orders, 20 customers, 20 lists of lines
    assertEquals(PAGE + PAGE + PAGE * LINES, list.rows);
  }

  /** An eager association is loaded even if nobody looks at it, one query per customer. */
  @Test
  void eagerDoesNotHelpAListQuery() {
    Measured<?> list =
        measure(
            "eager customer, never read",
            plain,
            em ->
                em.createQuery("select o from OrderWithEagerCustomer o order by o.id desc", OrderWithEagerCustomer.class)
                    .setMaxResults(PAGE)
                    .getResultList());
    assertEquals(1 + PAGE, list.queries);

    Measured<?> one = measure("eager customer, find", plain, em -> List.of(em.find(OrderWithEagerCustomer.class, 1L)));
    assertEquals(1, one.queries); // find does join, which is why eager looks fine on a detail page
  }

  @Test
  void joinFetchIsOneQueryButOlderVersionsReadTheWholeTable() {
    Measured<OrderRow> list = measure("join fetch", plain, em -> OrderList.render(new OrderList(em).joinFetchLines(PAGE)));

    assertPage(list);
    assertEquals(1, list.queries);
    assertEquals((PAGES_IN_SQL ? PAGE : ORDERS) * LINES, list.rows);
    assertEquals(PAGES_IN_SQL, limitsInSql(list.sql.get(0)));
  }

  @Test
  void theSettingTurnsPagingInMemoryIntoAnError() {
    EntityManagerFactory strict = db.factory(Map.of("hibernate.query.fail_on_pagination_over_collection_fetch", true));
    try {
      Function<EntityManager, List<OrderRow>> page = em -> OrderList.render(new OrderList(em).joinFetchLines(PAGE));
      if (PAGES_IN_SQL) {
        assertPage(measure("join fetch, strict", strict, page));
      } else {
        PersistenceException e = assertThrows(PersistenceException.class, () -> Database.call(strict, page));
        System.out.println("RESULT join fetch, strict: " + e.getMessage());
      }
    } finally {
      strict.close();
    }
  }

  @Test
  void joinTheCustomerAndLoadTheLinesInABatch() {
    Measured<OrderRow> list =
        measure("batch", batched, em -> OrderList.render(new OrderList(em).joinFetchCustomer(PAGE)));

    assertPage(list);
    assertEquals(2, list.queries);
    assertEquals(PAGE + PAGE * LINES, list.rows);
    assertTrue(limitsInSql(list.sql.get(0)));
  }

  /** The setting is global: without touching the query, customers and lines both come in batches. */
  @Test
  void theSettingAloneTakesThePlainListTo3Queries() {
    Measured<OrderRow> list = measure("plain, batch", batched, em -> OrderList.render(new OrderList(em).plain(PAGE)));

    assertPage(list);
    assertEquals(3, list.queries);
  }

  /** The annotation does the same for one collection only. */
  @Test
  void batchSizeOnOneCollection() {
    Measured<OrderWithSets> list =
        measure(
            "@BatchSize on the lines",
            plain,
            em -> {
              List<OrderWithSets> orders =
                  em.createQuery("select o from OrderWithSets o order by o.id desc", OrderWithSets.class)
                      .setMaxResults(PAGE)
                      .getResultList();
              orders.forEach(o -> assertEquals(LINES, o.getLines().size()));
              return orders;
            });
    assertEquals(2, list.queries);
  }

  /** With one customer behind all orders the customer queries shrink to one and that half of the problem hides. */
  @Test
  void theSameCustomerEverywhereHidesTheCustomerQueries() {
    Database.run(
        plain,
        em -> {
          Customer customer = new Customer(5000L, "Same");
          em.persist(customer);
          for (long id = 5001; id <= 5000 + PAGE; id++) {
            em.persist(new Order(id, customer));
          }
          em.flush();
          em.clear();
          db.sql.clear();
          assertEquals(PAGE, OrderList.render(new OrderList(em).plain(PAGE)).size());
          System.out.println("RESULT plain, same customer: " + db.sql.size() + " queries");
          assertEquals(1 + 1 + PAGE, db.sql.size());
          // these orders have no lines; they still belong on the list
          assertEquals(new OrderRow(5000L + PAGE, "Same", 0), new OrderList(em).rows(PAGE).get(0));
          em.getTransaction().setRollbackOnly();
        });
  }

  @Test
  void aSmallerBatchMeansMoreQueries() {
    EntityManagerFactory eight = db.factory(Map.of("hibernate.default_batch_fetch_size", 8));
    try {
      Measured<OrderRow> list =
          measure("batch of 8", eight, em -> OrderList.render(new OrderList(em).joinFetchCustomer(PAGE)));
      assertPage(list);
      assertEquals(4, list.queries); // the orders, then 8 + 8 + 4 lists of lines
    } finally {
      eight.close();
    }
  }

  @Test
  void idsFirstThenTheLines() {
    Measured<OrderRow> list = measure("ids first", plain, em -> OrderList.render(new OrderList(em).idsFirst(PAGE)));

    assertPage(list);
    assertEquals(2, list.queries);
    assertEquals(PAGE + PAGE * LINES, list.rows);
  }

  @Test
  void withoutEntitiesOneRowPerOrderIsEnough() {
    Measured<OrderRow> list = measure("rows only", plain, em -> new OrderList(em).rows(PAGE));

    assertPage(list);
    assertEquals(1, list.queries);
    assertEquals(PAGE, list.rows);
  }

  @Test
  void twoListsCannotBeJoinFetchedTogether() {
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                Database.call(
                    plain,
                    em ->
                        em.createQuery(
                                "select o from Order o left join fetch o.lines left join fetch o.shipments", Order.class)
                            .getResultList()));
    assertInstanceOf(MultipleBagFetchException.class, e.getCause());
  }

  /** Sets make the error go away, not the multiplication: every line is sent once per shipment. */
  @Test
  void twoSetsMultiplyTheRows() {
    Measured<OrderWithSets> list =
        measure(
            "two sets",
            plain,
            em ->
                em.createQuery(
                        "select distinct o from OrderWithSets o left join fetch o.lines left join fetch o.shipments"
                            + " where o.id > :id",
                        OrderWithSets.class)
                    .setParameter("id", (long) ORDERS - PAGE)
                    .getResultList());
    assertEquals(PAGE, list.result.size());
    assertEquals(PAGE * LINES * SHIPMENTS, list.rows);
  }

  @Test
  void twoCollectionsInBatchesDoNotMultiply() {
    Measured<Order> list =
        measure(
            "two collections in batches",
            batched,
            em -> {
              List<Order> orders = new OrderList(em).joinFetchCustomer(PAGE);
              orders.forEach(
                  o -> {
                    assertEquals(LINES, o.getLines().size());
                    assertEquals(SHIPMENTS, o.getShipments().size());
                  });
              return orders;
            });
    assertEquals(3, list.queries);
    assertEquals(PAGE + PAGE * LINES + PAGE * SHIPMENTS, list.rows);
  }

  /** Why the guard below needs more than one order: with one, the count is 2 even without batches. */
  @Test
  void aSingleOrderHidesTheProblem() {
    assertEquals(2, measure("one order, no batch", plain, em -> OrderList.render(new OrderList(em).joinFetchCustomer(1))).queries);
    assertEquals(21, measure("20 orders, no batch", plain, em -> OrderList.render(new OrderList(em).joinFetchCustomer(PAGE))).queries);
  }

  /** The guard worth copying into a real project: it fails as soon as someone brings the N+1 back. */
  @Test
  void orderListSendsTwoQueries() {
    Statistics statistics = batched.unwrap(SessionFactory.class).getStatistics();
    statistics.clear();

    List<OrderRow> rows = Database.call(batched, em -> OrderList.render(new OrderList(em).joinFetchCustomer(20)));

    assertEquals(20, rows.size());
    assertEquals(2, statistics.getPrepareStatementCount());
  }

  private static void assertPage(Measured<OrderRow> list) {
    assertEquals(PAGE, list.result.size());
    for (int i = 0; i < PAGE; i++) {
      long id = ORDERS - i;
      assertEquals(new OrderRow(id, "Customer " + id, LINES * 100L), list.result.get(i));
    }
  }

  private static boolean limitsInSql(String sql) {
    return sql.contains("fetch first") || sql.contains("rows only") || sql.contains("limit ?");
  }

  private static <T> Measured<T> measure(
      String name, EntityManagerFactory factory, Function<EntityManager, List<T>> work) {
    db.sql.clear();
    db.counter.rows.set(0);
    List<T> result = Database.call(factory, work);
    Measured<T> measured = new Measured<>(result, List.copyOf(db.sql), db.sql.size(), db.counter.rows.get());
    assertFalse(measured.sql.isEmpty());
    System.out.println("RESULT " + name + ": " + measured.queries + " queries, " + measured.rows + " rows");
    return measured;
  }

  private record Measured<T>(List<T> result, List<String> sql, int queries, int rows) {}
}
