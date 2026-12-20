package com.hipatiya.examples.threads;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** What has to be true for "pass the id, start after the commit, limit with a semaphore" to work. */
class JobPreconditionsTest {

  private static AnnotationConfigApplicationContext app;
  private static EntityManagerFactory factory;
  private static EntityManager em;
  private static TransactionTemplate transaction;

  @BeforeAll
  static void start() {
    App.database = new Database();
    app = new AnnotationConfigApplicationContext(App.class);
    factory = app.getBean(EntityManagerFactory.class);
    em = SharedEntityManagerCreator.createSharedEntityManager(factory);
    transaction = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
  }

  @AfterAll
  static void stop() throws IOException {
    app.close();
    App.database.close();
  }

  /** Both rows are read, the cancellation commits, and then the job writes every column of the order. */
  @Test
  void aCancellationDuringTheJobNeedsAVersion() {
    run(x -> x.persist(new Order(9001L)));
    run(x -> x.persist(new VersionedOrder(9001L)));

    run(
        x -> {
          Order order = x.find(Order.class, 9001L);
          onAnotherThread(y -> y.find(Order.class, 9001L).cancel());
          order.setInvoiceNumber("INV-9001");
        });
    run(x -> assertFalse(x.find(Order.class, 9001L).isCancelled(), "the cancellation is gone"));

    assertThrows(
        ObjectOptimisticLockingFailureException.class,
        () ->
            run(
                x -> {
                  VersionedOrder order = x.find(VersionedOrder.class, 9001L);
                  onAnotherThread(y -> y.find(VersionedOrder.class, 9001L).cancel());
                  order.setInvoiceNumber("INV-9001");
                }));
    run(x -> assertTrue(x.find(VersionedOrder.class, 9001L).isCancelled()));
  }

  /** The listener runs on the publishing thread, so nothing has started when publishEvent returns. */
  @Test
  void anEventPublishedOutsideATransactionIsDropped() {
    run(x -> x.persist(new Order(9002L)));
    int started = App.STARTED.get();
    app.publishEvent(new OrderPlaced(9002L));
    assertEquals(started, App.STARTED.get());
    run(x -> assertNull(x.find(Order.class, 9002L).getInvoiceNumber()));
  }

  /** With open-in-view the EntityManager outlives the caller's transaction, so lazy lines still load. */
  @Test
  void linesStillLoadWhileTheCallersEntityManagerIsOpen() throws Exception {
    run(x -> x.persist(new Order(9003L, "a", "b")));
    EntityManager request = factory.createEntityManager();
    TransactionSynchronizationManager.bindResource(factory, new EntityManagerHolder(request));
    try {
      Order order = transaction.execute(status -> em.find(Order.class, 9003L));
      assertEquals(2, app.getBean(Invoices.class).countLines(order).get(10, TimeUnit.SECONDS));
    } finally {
      TransactionSynchronizationManager.unbindResource(factory);
      request.close();
    }
  }

  @Test
  void theSemaphoreHelpsOnlyBeforeTheTransaction() throws Exception {
    assertEquals(0, failures(false));
    assertTrue(failures(true) > 100, "begin has already taken a connection");
  }

  private static int failures(boolean insideTheTransaction) throws Exception {
    Semaphore permits = new Semaphore(Database.POOL_SIZE);
    Runnable task =
        insideTheTransaction
            ? () -> run(x -> withPermit(permits, JobPreconditionsTest::slowQuery))
            : () -> withPermit(permits, () -> run(x -> slowQuery()));
    List<Future<?>> tasks = new ArrayList<>();
    int failed = 0;
    try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
      for (int i = 0; i < 200; i++) {
        tasks.add(threads.submit(task));
      }
      for (Future<?> future : tasks) {
        try {
          future.get(60, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
          failed++;
        }
      }
    }
    return failed;
  }

  private static void withPermit(Semaphore permits, Runnable work) {
    permits.acquireUninterruptibly();
    try {
      work.run();
    } finally {
      permits.release();
    }
  }

  private static void slowQuery() {
    em.createNativeQuery("select 1 from pg_sleep(0.1)").getSingleResult();
  }

  private static void run(Consumer<EntityManager> work) {
    transaction.executeWithoutResult(status -> work.accept(em));
  }

  private static void onAnotherThread(Consumer<EntityManager> work) {
    CompletableFuture.runAsync(() -> run(work)).join();
  }
}
