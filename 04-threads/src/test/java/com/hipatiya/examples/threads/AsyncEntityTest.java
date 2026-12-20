package com.hipatiya.examples.threads;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.hibernate.LazyInitializationException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.SpringVersion;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** What happens when an entity, or only its id, goes to an @Async method. */
class AsyncEntityTest {

  private static final AtomicLong IDS = new AtomicLong();

  private static AnnotationConfigApplicationContext app;
  private static Invoices invoices;
  private static TransactionTemplate transaction;
  private static EntityManager em;

  @BeforeAll
  static void start() {
    App.database = new Database();
    app = new AnnotationConfigApplicationContext(App.class);
    invoices = app.getBean(Invoices.class);
    transaction = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
    em = SharedEntityManagerCreator.createSharedEntityManager(app.getBean(EntityManagerFactory.class));
    System.out.println(
        "Spring " + SpringVersion.getVersion() + ", Hibernate " + org.hibernate.Version.getVersionString()
            + ", Java " + System.getProperty("java.version"));
  }

  @AfterAll
  static void stop() throws IOException {
    app.close();
    App.database.close();
  }

  @Test
  void aChangeToTheCallersEntityIsLostWithoutAnError() throws Exception {
    Long id = placeOrder();
    Order order = load(id);

    invoices.issue(order);
    waitForAsyncWork();

    assertEquals("INV-" + id, order.getInvoiceNumber()); // the object in memory looks right
    assertNull(load(id).getInvoiceNumber()); // the row never changed
    assertTrue(App.UNCAUGHT.isEmpty());
    System.out.println("RESULT entity passed: no error, invoice number in the table: null");
  }

  /** The same call, but the caller has not committed yet: its own commit finds the change and writes it. */
  @Test
  void theChangeIsSavedIfTheCallerCommitsLater() {
    Long id = placeOrder();
    transaction.executeWithoutResult(
        status -> {
          Order order = em.find(Order.class, id);
          invoices.issue(order);
          waitForAsyncWork();
        });
    assertEquals("INV-" + id, load(id).getInvoiceNumber());
    System.out.println("RESULT entity passed while the caller is open: the caller's commit saves the number");
  }

  @Test
  void withAVersionColumnMergeIsRefusedAndTheCancellationStays() {
    Long id = IDS.incrementAndGet();
    transaction.executeWithoutResult(status -> em.persist(new VersionedOrder(id)));
    VersionedOrder order = transaction.execute(status -> em.find(VersionedOrder.class, id));
    transaction.executeWithoutResult(status -> em.find(VersionedOrder.class, id).cancel());

    invoices.issueWithMerge(order);
    waitForAsyncWork();

    VersionedOrder saved = transaction.execute(status -> em.find(VersionedOrder.class, id));
    assertTrue(saved.isCancelled());
    assertNull(saved.getInvoiceNumber());
    assertEquals(1, App.UNCAUGHT.size());
    System.out.println("RESULT merge with @Version: " + App.UNCAUGHT.get(0).getClass().getName());
    App.UNCAUGHT.clear();
  }

  @Test
  void mergeSavesTheNumberAndUndoesTheCancellation() throws Exception {
    Long id = placeOrder();
    Order order = load(id);
    transaction.executeWithoutResult(status -> em.find(Order.class, id).cancel()); // meanwhile, someone cancels it

    invoices.issueWithMerge(order);
    waitForAsyncWork();

    assertEquals("INV-" + id, load(id).getInvoiceNumber());
    assertFalse(load(id).isCancelled());
    System.out.println("RESULT merge: invoice number saved, cancellation overwritten");
  }

  @Test
  void withTheIdTheCancellationStays() throws Exception {
    Long id = placeOrder();
    load(id);
    transaction.executeWithoutResult(status -> em.find(Order.class, id).cancel());

    invoices.issue(id);
    waitForAsyncWork();

    assertEquals("INV-" + id, load(id).getInvoiceNumber());
    assertTrue(load(id).isCancelled());
    System.out.println("RESULT id after a cancellation: both changes are in the table");
  }

  @Test
  void withTheIdTheChangeIsSaved() throws Exception {
    Long id = placeOrder();

    invoices.issue(id);
    waitForAsyncWork();

    assertEquals("INV-" + id, load(id).getInvoiceNumber());
    System.out.println("RESULT id passed: invoice number is saved");
  }

  @Test
  void aLazyFieldFailsAfterTheCallerHasCommitted() {
    Order order = load(placeOrder());

    ExecutionException e = assertThrows(ExecutionException.class, () -> get(invoices.countLines(order)));

    assertInstanceOf(LazyInitializationException.class, e.getCause());
    System.out.println("RESULT lazy field after the commit: " + e.getCause().getClass().getSimpleName());
  }

  /** Before the caller commits, the lazy field loads, but through the caller's session and its connection. */
  @Test
  void aLazyFieldUsesTheCallersConnectionWhileTheCallerIsStillOpen() {
    Long id = placeOrder();
    transaction.executeWithoutResult(
        status -> {
          Order order = em.find(Order.class, id);
          // an uncommitted line that only the caller's own database transaction can see
          em.createNativeQuery("insert into OrderLine (id, product, order_id) values (:line, 'uncommitted', :order)")
              .setParameter("line", id * 100 + 50)
              .setParameter("order", id)
              .executeUpdate();

          int lines = unchecked(() -> get(invoices.countLines(order)));

          assertEquals(3, lines); // two committed lines and the uncommitted one
          System.out.println("RESULT lazy field while the caller is open: sees the caller's uncommitted row");
          status.setRollbackOnly();
        });
  }

  /** The error exists, but it goes to a handler on the other thread. The caller commits as if all went well. */
  @Test
  void theCallerDoesNotSeeTheErrorOfAVoidMethod() {
    Long id = IDS.incrementAndGet();
    transaction.executeWithoutResult(
        status -> {
          em.persist(new Order(id, "keyboard"));
          em.flush();
          invoices.issue(id); // not committed yet, so find returns null over there
          waitForAsyncWork();
        });
    assertEquals(1, App.UNCAUGHT.size());
    assertNull(load(id).getInvoiceNumber());
    System.out.println("RESULT void method, id before the commit: " + App.UNCAUGHT.get(0).getClass().getSimpleName()
        + " on the async thread, nothing in the caller");
    App.UNCAUGHT.clear();
  }

  @Test
  void theIdIsNotVisibleBeforeTheCallerCommits() throws Exception {
    Long id = IDS.incrementAndGet();
    boolean before =
        transaction.execute(
            status -> {
              em.persist(new Order(id, "keyboard", "mouse"));
              em.flush();
              return unchecked(() -> get(invoices.exists(id)));
            });

    assertFalse(before);
    assertTrue(get(invoices.exists(id)));
    System.out.println("RESULT id sent before the commit: not found; after the commit: found");
  }

  @Test
  void afterCommitListenerStartsTheWorkOnlyWhenTheOrderIsThere() throws Exception {
    Long id = IDS.incrementAndGet();
    transaction.executeWithoutResult(
        status -> {
          em.persist(new Order(id, "keyboard", "mouse"));
          app.publishEvent(new OrderPlaced(id));
        });
    waitForAsyncWork();
    assertEquals("INV-" + id, load(id).getInvoiceNumber());

    Long cancelled = IDS.incrementAndGet();
    int started = App.STARTED.get();
    transaction.executeWithoutResult(
        status -> {
          em.persist(new Order(cancelled, "keyboard"));
          app.publishEvent(new OrderPlaced(cancelled));
          status.setRollbackOnly();
        });
    assertEquals(started, App.STARTED.get());
    System.out.println("RESULT event after commit: invoice saved; after a rollback nothing starts");
  }

  /** The EntityManager Spring injects is a proxy; each thread's transaction gets its own one behind it. */
  @Test
  void theInjectedEntityManagerIsADifferentOneOnEachThread() {
    HikariDataSource pool = app.getBean(HikariDataSource.class);
    Long id = placeOrder();
    transaction.executeWithoutResult(
        status -> {
          Order mine = em.find(Order.class, id);
          assertEquals(1, Database.inUse(pool));
          Order theirs =
              unchecked(
                  () ->
                      get(
                          app.getBean(ThreadPoolTaskExecutor.class)
                              .submit(
                                  () ->
                                      transaction.execute(
                                          s -> {
                                            assertEquals(2, Database.inUse(pool));
                                            return em.find(Order.class, id);
                                          }))));
          assertTrue(mine != theirs);
        });
    System.out.println("RESULT injected EntityManager, two threads: two sessions, two connections");
  }

  private static Long placeOrder() {
    Long id = IDS.incrementAndGet();
    transaction.executeWithoutResult(status -> em.persist(new Order(id, "keyboard", "mouse")));
    return id;
  }

  private static Order load(Long id) {
    return transaction.execute(status -> em.find(Order.class, id));
  }

  private static void waitForAsyncWork() {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (App.FINISHED.get() < App.STARTED.get()) {
      assertTrue(System.nanoTime() < deadline, "the background work did not finish");
      Thread.onSpinWait();
    }
  }

  private static <T> T get(Future<T> future) throws Exception {
    return future.get(10, TimeUnit.SECONDS);
  }

  private static <T> T unchecked(Callable<T> work) {
    try {
      return work.call();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
