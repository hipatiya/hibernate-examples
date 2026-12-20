package com.hipatiya.examples.threads;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/**
 * Two threads, one real EntityManager. The threads take turns, so nothing here depends on timing: even without a race
 * they end up in the same transaction.
 */
class SharedEntityManagerTest {

  private static AnnotationConfigApplicationContext app;
  private static EntityManagerFactory factory;
  private static final ExecutorService OTHER_THREAD = Executors.newSingleThreadExecutor();

  @BeforeAll
  static void start() {
    App.database = new Database();
    app = new AnnotationConfigApplicationContext(App.class);
    factory = app.getBean(EntityManagerFactory.class);
  }

  @AfterAll
  static void stop() throws IOException {
    OTHER_THREAD.shutdownNow();
    app.close();
    App.database.close();
  }

  @Test
  void theSecondThreadCannotHaveItsOwnTransaction() throws Exception {
    EntityManager shared = factory.createEntityManager();
    try {
      shared.getTransaction().begin();
      ExecutionException e =
          assertThrows(
              ExecutionException.class,
              () ->
                  onOtherThread(
                      () -> {
                        shared.getTransaction().begin();
                        return null;
                      }));
      assertInstanceOf(IllegalStateException.class, e.getCause());
      System.out.println("RESULT second begin: " + e.getCause());
    } finally {
      shared.getTransaction().rollback();
      shared.close();
    }
  }

  @Test
  void oneThreadsRollbackDropsTheOtherThreadsWork() throws Exception {
    HikariDataSource pool = app.getBean(HikariDataSource.class);
    EntityManager shared = factory.createEntityManager();
    try {
      shared.getTransaction().begin();
      shared.persist(new Order(1L, "keyboard"));
      onOtherThread(
          () -> {
            shared.persist(new Order(2L, "mouse"));
            shared.flush();
            return null;
          });
      assertEquals(1, Database.inUse(pool));
      shared.getTransaction().rollback(); // the first thread gives up on its own order
    } finally {
      shared.close();
    }
    assertNull(find(1L));
    assertNull(find(2L));
    System.out.println("RESULT shared EntityManager: one connection, the other thread's order is gone too");
  }

  @Test
  void withOneEntityManagerPerThreadOnlyTheRolledBackOrderIsGone() throws Exception {
    EntityManager mine = factory.createEntityManager();
    try {
      mine.getTransaction().begin();
      mine.persist(new Order(3L, "keyboard"));
      onOtherThread(
          () -> {
            EntityManager own = factory.createEntityManager();
            try {
              own.getTransaction().begin();
              own.persist(new Order(4L, "mouse"));
              own.getTransaction().commit();
            } finally {
              own.close();
            }
            return null;
          });
      mine.getTransaction().rollback();
    } finally {
      mine.close();
    }
    assertNull(find(3L));
    assertNotNull(find(4L));
    System.out.println("RESULT one EntityManager per thread: only the rolled back order is gone");
  }

  private static <T> T onOtherThread(Callable<T> work) throws Exception {
    return OTHER_THREAD.submit(work).get(10, TimeUnit.SECONDS);
  }

  private static Order find(Long id) {
    EntityManager em = factory.createEntityManager();
    try {
      return em.find(Order.class, id);
    } finally {
      em.close();
    }
  }
}
