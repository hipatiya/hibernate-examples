package com.hipatiya.examples.bulk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.IntStream;
import org.hibernate.BaseSessionEventListener;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.Version;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** 10,000 products from a supplier's file, counted in round trips to the database. */
class BulkInsertTest {

  static final int ROWS = 10_000;
  static final boolean HIBERNATE_7 = Version.getVersionString().startsWith("7");
  static final List<ProductRow> FEED =
      IntStream.rangeClosed(1, ROWS).mapToObj(i -> new ProductRow("Product " + i, i)).toList();

  static Database db;
  static EntityManagerFactory noBatch;
  static EntityManagerFactory batch;

  @BeforeAll
  static void start() {
    System.out.println("Hibernate " + Version.getVersionString());
    db = new Database();
    noBatch = db.factory(Map.of());
    batch = db.factory(Map.of("hibernate.jdbc.batch_size", 50));
  }

  @AfterAll
  static void stop() throws Exception {
    noBatch.close();
    batch.close();
    db.close();
  }

  static Consumer<EntityManager> persistAll(IntFunction<Object> make) {
    return em -> IntStream.rangeClosed(1, ROWS).forEach(i -> em.persist(make.apply(i)));
  }

  static long count(String entity) {
    long[] count = new long[1];
    Database.run(
        noBatch, em -> count[0] = em.createQuery("select count(x) from " + entity + " x", Long.class).getSingleResult());
    return count[0];
  }

  /** Every number below depends on this. */
  @Test
  void theCounterCountsOneTripPerQueryAndOnePerCommit() {
    EntityManager em = noBatch.createEntityManager();
    em.getTransaction().begin();
    int start = CountingSocketFactory.ROUND_TRIPS.get();
    em.createNativeQuery("select 1").getSingleResult();
    assertEquals(1, CountingSocketFactory.ROUND_TRIPS.get() - start);
    em.createNativeQuery("select 2").getSingleResult();
    assertEquals(2, CountingSocketFactory.ROUND_TRIPS.get() - start);
    em.getTransaction().commit();
    assertEquals(3, CountingSocketFactory.ROUND_TRIPS.get() - start);
    em.close();
  }

  @Test
  void byDefaultEveryInsertIsARoundTrip() {
    int trips = Database.roundTrips("sequence, no batch", noBatch, persistAll(i -> new Product("P" + i, i)));
    assertEquals(200 + ROWS, trips); // 200 blocks of 50 ids
  }

  @Test
  void aBatchOf50() {
    int trips = Database.roundTrips("sequence, batch", batch, persistAll(i -> new Product("P" + i, i)));
    assertEquals(200 + 200, trips); // ids + inserts
  }

  @Test
  void identityIgnoresTheSetting() {
    IntFunction<Object> make = i -> new ProductWithIdentity("P" + i, i);
    assertEquals(ROWS, Database.roundTrips("identity, no batch", noBatch, persistAll(make)));
    assertEquals(ROWS, Database.roundTrips("identity, batch", batch, persistAll(make)));
  }

  /** The inserts are batched, but now every id is a round trip. */
  @Test
  void allocationSize1BringsTheTripsBack() {
    int trips = Database.roundTrips("allocationSize 1, batch", batch, persistAll(i -> new ProductWithSmallSequence("P" + i, i)));
    assertEquals(ROWS + 200, trips);
  }

  @Test
  void flushAndClearKeepTheSessionSmallAtTheSamePrice() {
    long before = count("Product");
    int trips =
        Database.roundTrips(
            "import with flush and clear",
            batch,
            em -> {
              new ProductImport(em).importAll(FEED);
              assertEquals(0, managed(em));
            });
    assertEquals(400, trips);
    assertEquals(before + ROWS, count("Product"));

    Database.roundTrips(
        "import without them",
        batch,
        em -> {
          persistAll(i -> new Product("P" + i, i)).accept(em);
          assertEquals(ROWS, managed(em));
        });
  }

  static int managed(EntityManager em) {
    return em.unwrap(Session.class).getStatistics().getEntityCount();
  }

  /** flush() looks at every object in the session, so without clear() each one costs more than the last. */
  @Test
  void flushWithoutClearLooksAtTheSameObjectsAgainAndAgain() {
    assertEquals(ROWS, lookedAt(true));
    assertEquals(1_015_000, lookedAt(false));
  }

  static long lookedAt(boolean clear) {
    long[] total = new long[1];
    Database.run(
        batch,
        em -> {
          em.unwrap(Session.class)
              .addEventListeners(
                  new BaseSessionEventListener() {
                    @Override
                    public void flushEnd(int numberOfEntities, int numberOfCollections) {
                      total[0] += numberOfEntities;
                    }
                  });
          for (int i = 1; i <= ROWS; i++) {
            em.persist(new Product("P" + i, i));
            if (i % 50 == 0) {
              em.flush();
              if (clear) {
                em.clear();
              }
            }
          }
        });
    System.out.println("RESULT objects looked at by flush, clear=" + clear + ": " + total[0]);
    return total[0];
  }

  @Test
  void clearWithoutFlushLosesTheRows() {
    long before = count("Product");
    Database.run(
        batch,
        em -> {
          em.persist(new Product("Lost", 1));
          em.clear();
        });
    assertEquals(before, count("Product"));
  }

  /** clear() forgets everything, also the object that was loaded before the loop. */
  @Test
  void clearDetachesWhatWasLoadedBeforeTheLoop() {
    Long[] id = new Long[1];
    Database.run(
        batch,
        em -> {
          Product first = new Product("First", 1);
          em.persist(first);
          id[0] = first.getId();
        });
    Database.run(
        batch,
        em -> {
          Product first = em.find(Product.class, id[0]);
          new ProductImport(em).importAll(FEED.subList(0, 50));
          first.setPrice(99);
        });
    Database.run(batch, em -> assertEquals(1, em.find(Product.class, id[0]).getPrice()));
  }

  @Test
  void ordersAndLinesNeedOrderInserts() {
    EntityManagerFactory ordered =
        db.factory(Map.of("hibernate.jdbc.batch_size", 50, "hibernate.order_inserts", true));
    int mixed = Database.roundTrips("1000 orders, 5 lines each", batch, orders(1));
    int sorted = Database.roundTrips("the same, order_inserts", ordered, orders(1001));
    ordered.close();
    assertEquals(2000, mixed);
    assertEquals(120, sorted);
  }

  static Consumer<EntityManager> orders(int firstId) {
    return em -> IntStream.range(firstId, firstId + 1000).forEach(i -> em.persist(new Order((long) i, 5)));
  }

  /** The driver merges the rows of a batch into fewer statements, which does not change the number of trips. */
  @Test
  void rewritingTheBatchDoesNotSaveTrips() {
    EntityManagerFactory rewriting = db.factory(Map.of("hibernate.jdbc.batch_size", 50), true);
    int trips = Database.roundTrips("reWriteBatchedInserts", rewriting, em -> new ProductImport(em).importAll(FEED));
    rewriting.close();
    assertEquals(400, trips);
  }

  /**
   * Hibernate 7 no longer applies hibernate.jdbc.batch_size to a stateless session. Asking for ids sends the waiting
   * batch, so the blocks of ids and the batches must start together to get a round number: hence the new factories.
   */
  @Test
  void statelessSession() {
    EntityManagerFactory batch = db.factory(Map.of("hibernate.jdbc.batch_size", 50));
    int withSetting = Database.statelessRoundTrips("stateless, setting", batch, s -> FEED.forEach(r -> s.insert(new Product(r.name(), r.price()))));
    assertEquals(HIBERNATE_7 ? 200 + ROWS : 400, withSetting);

    int withCall =
        Database.statelessRoundTrips(
            "stateless, setJdbcBatchSize",
            batch,
            s -> {
              s.setJdbcBatchSize(50);
              FEED.forEach(r -> s.insert(new Product(r.name(), r.price())));
            });
    batch.close();
    assertEquals(400, withCall);
  }

  @Test
  void statelessImportWritesTheLastPartialBatchToo() {
    long before = count("Product");
    new StatelessImport(batch.unwrap(SessionFactory.class)).importAll(FEED.subList(0, 120));
    assertEquals(before + 120, count("Product"));
  }

  @Test
  void statelessSessionDoesNotCascade() {
    long orders = count("Order");
    long lines = count("OrderLine");
    Database.statelessRoundTrips("stateless order", noBatch, s -> s.insert(new Order(9001L, 5)));
    assertEquals(orders + 1, count("Order"));
    assertEquals(lines, count("OrderLine"));
  }

  @Test
  void identityInsertsInsidePersist() {
    long before = count("ProductWithIdentity");
    Database.run(
        batch,
        em -> {
          em.createNativeQuery("select 1").getSingleResult();
          int start = CountingSocketFactory.ROUND_TRIPS.get();
          for (int i = 1; i <= 50; i++) {
            ProductWithIdentity product = new ProductWithIdentity("P" + i, i);
            em.persist(product);
            assertNotNull(product.getId());
            assertEquals(i, CountingSocketFactory.ROUND_TRIPS.get() - start);
          }
        });
    assertEquals(before + 50, count("ProductWithIdentity"));
  }

  @Test
  void fiftyProductsTakeTwoTrips() {
    EntityManagerFactory fresh = db.factory(Map.of("hibernate.jdbc.batch_size", 50));
    int trips = Database.roundTrips("50 products", fresh, em -> FEED.subList(0, 50).forEach(r -> em.persist(new Product(r.name(), r.price()))));
    fresh.close();
    assertEquals(2, trips);
  }

  /** An id set by the application is fine with persist(); merge() first asks the database whether the row is there. */
  @Test
  void mergeSelectsEveryAssignedIdFirst() {
    int persisted = Database.roundTrips("assigned id, persist", batch, em -> IntStream.range(0, 1000).forEach(i -> em.persist(new Order(20_000L + i, 0))));
    int merged = Database.roundTrips("assigned id, merge", batch, em -> IntStream.range(0, 1000).forEach(i -> em.merge(new Order(30_000L + i, 0))));
    assertEquals(20, persisted);
    assertEquals(1000 + 20, merged);
  }

  /** show_sql prints one line per row, batched or not; the batch log shows what really happens. */
  @Test
  void showSqlHidesTheBatch() {
    EntityManagerFactory logging = db.factory(Map.of("hibernate.jdbc.batch_size", 50, "hibernate.show_sql", true));
    List<String> messages = new ArrayList<>();
    Handler handler =
        new Handler() {
          @Override
          public void publish(LogRecord record) {
            messages.add(record.getLoggerName() + " " + record.getMessage() + " " + Arrays.toString(record.getParameters()));
          }

          @Override
          public void flush() {}

          @Override
          public void close() {}
        };
    Logger logger = Logger.getLogger("org.hibernate.orm.jdbc.batch");
    logger.setLevel(Level.ALL);
    logger.addHandler(handler);
    PrintStream console = System.out;
    ByteArrayOutputStream printed = new ByteArrayOutputStream();
    int trips;
    try {
      System.setOut(new PrintStream(printed, true));
      trips = Database.roundTrips("two products", logging, em -> FEED.subList(0, 2).forEach(r -> em.persist(new Product(r.name(), r.price()))));
    } finally {
      System.setOut(console);
      logger.removeHandler(handler);
      logger.setLevel(null);
      logging.close();
    }
    messages.forEach(message -> System.out.println("RESULT batch log: " + message));
    assertEquals(2, trips); // ids + one batch
    assertEquals(2, printed.toString().lines().filter(line -> line.contains("insert into Product")).count());
    if (HIBERNATE_7) {
      assertFalse(messages.isEmpty());
    }
  }

  /** The sequence in the database must step by the allocationSize; Hibernate checks it at startup. */
  @Test
  void aSequenceWithAnotherIncrementStopsTheStartup() {
    Database.run(noBatch, em -> em.createNativeQuery("alter sequence product_seq increment by 1").executeUpdate());
    try {
      RuntimeException error = assertThrows(RuntimeException.class, () -> db.factory(Map.of()).close());
      Throwable cause = error;
      while (cause.getCause() != null) {
        cause = cause.getCause();
      }
      System.out.println("RESULT increment mismatch: " + cause.getMessage());
      assertTrue(cause.getMessage().contains("product_seq"), cause.getMessage());
    } finally {
      Database.run(noBatch, em -> em.createNativeQuery("alter sequence product_seq increment by 50").executeUpdate());
    }
  }
}
