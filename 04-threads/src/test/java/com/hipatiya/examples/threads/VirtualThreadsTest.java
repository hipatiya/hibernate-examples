package com.hipatiya.examples.threads;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/** 200 virtual threads, 10 connections. Each thread runs one query that keeps its connection for 100 ms. */
class VirtualThreadsTest {

  private static final int THREADS = 200;

  private static AnnotationConfigApplicationContext app;

  @BeforeAll
  static void start() {
    App.database = new Database();
    app = new AnnotationConfigApplicationContext(App.class);
  }

  @AfterAll
  static void stop() throws IOException {
    app.close();
    App.database.close();
  }

  @Test
  void moreThreadsDoNotMeanMoreConnections() throws Exception {
    // no real limit: there is a permit for every thread
    int failed = failedQueries(Executors.newVirtualThreadPerTaskExecutor(), new Semaphore(THREADS));

    assertTrue(failed > 0);
    System.out.println("RESULT virtual threads without a limit: " + failed + " of " + THREADS + " failed");
  }

  /** A classic thread pool of 10 was the limit all along. */
  @Test
  void aThreadPoolOfThePoolSizeLimitsTheSameWork() throws Exception {
    int failed = failedQueries(Executors.newFixedThreadPool(Database.POOL_SIZE), new Semaphore(THREADS));

    assertEquals(0, failed);
    System.out.println("RESULT 10 platform threads: 0 of " + THREADS + " failed");
  }

  /** The queue does not go away. It moves from the pool, which times out, to the semaphore, which waits. */
  @Test
  void aSemaphoreOfThePoolSizeKeepsTheQueueOutOfThePool() throws Exception {
    long start = System.nanoTime();
    int failed =
        failedQueries(Executors.newVirtualThreadPerTaskExecutor(), new Semaphore(Database.POOL_SIZE));
    long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

    assertEquals(0, failed);
    assertTrue(millis >= THREADS / Database.POOL_SIZE * 100L); // still 20 rounds of 100 ms
    System.out.println("RESULT virtual threads with a semaphore: 0 of " + THREADS + " failed, " + millis + " ms");
  }

  private static int failedQueries(ExecutorService threads, Semaphore limit) throws Exception {
    EntityManagerFactory factory = app.getBean(EntityManagerFactory.class);
    HikariDataSource pool = app.getBean(HikariDataSource.class);
    int failed = 0;
    try (ExecutorService executor = threads) {
      List<Future<Throwable>> results = new ArrayList<>();
      for (int i = 0; i < THREADS; i++) {
        results.add(
            executor.submit(
                () -> {
                  limit.acquire();
                  try {
                    slowQuery(factory);
                    return null;
                  } catch (RuntimeException e) {
                    return e;
                  } finally {
                    limit.release();
                  }
                }));
      }
      for (Future<Throwable> result : results) {
        Throwable e = result.get(30, TimeUnit.SECONDS);
        if (e != null) {
          assertTrue(causedByFullPool(e), e::toString); // any other error would be a broken test
          failed++;
        }
      }
    }
    assertEquals(0, Database.inUse(pool));
    return failed;
  }

  private static void slowQuery(EntityManagerFactory factory) {
    EntityManager em = factory.createEntityManager();
    try {
      em.createNativeQuery("select 1 from pg_sleep(0.1)").getSingleResult();
    } finally {
      em.close();
    }
  }

  private static boolean causedByFullPool(Throwable e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof SQLTransientConnectionException) {
        return true;
      }
    }
    return false;
  }
}
