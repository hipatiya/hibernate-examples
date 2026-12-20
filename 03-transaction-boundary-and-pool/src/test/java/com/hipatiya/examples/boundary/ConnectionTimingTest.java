package com.hipatiya.examples.boundary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** When does Hibernate take a connection from the pool, and when does it give it back? */
class ConnectionTimingTest {

  private static Database db;

  @BeforeAll
  static void start() {
    db = new Database();
  }

  @AfterAll
  static void stop() throws IOException {
    db.close();
  }

  @Test
  void byDefaultBeginTakesTheConnection() {
    assertEquals(List.of(0, 1, 1, 0), connectionsInUse(true, Map.of()));
  }

  /** The pool hands out connections with autocommit already off, and Hibernate is told so. */
  @Test
  void withAutocommitOffTheFirstQueryTakesIt() {
    assertEquals(
        List.of(0, 0, 1, 0),
        connectionsInUse(false, Map.of("hibernate.connection.provider_disables_autocommit", "true")));
  }

  @Test
  void holdKeepsItUntilTheEntityManagerIsClosed() {
    assertEquals(
        List.of(0, 1, 1, 1),
        connectionsInUse(true, Map.of("hibernate.connection.handling_mode", "DELAYED_ACQUISITION_AND_HOLD")));
  }

  /** The same setting on a pool that still hands out connections with autocommit on: rollback undoes nothing. */
  @Test
  void theSettingAloneBreaksRollback() {
    try (HikariDataSource pool = db.pool(true)) {
      EntityManagerFactory factory =
          db.factory(pool, Map.of("hibernate.connection.provider_disables_autocommit", "true"));
      EntityManager em = factory.createEntityManager();
      em.getTransaction().begin();
      em.persist(new Account(99L, 100));
      em.flush();
      String rollback;
      try {
        em.getTransaction().rollback();
        rollback = "no error";
      } catch (RuntimeException e) {
        rollback = e.getClass().getSimpleName() + " <- " + e.getCause();
      }
      em.close();

      EntityManager other = factory.createEntityManager();
      Account stored = other.find(Account.class, 99L);
      System.out.println("RESULT autocommit on, flag set: rollback=" + rollback + ", row stored=" + (stored != null));
      assertNotNull(stored);
      other.close();
      factory.close();
    }
  }

  /** Connections in use after: opening the EntityManager, begin, the first query, commit. */
  private static List<Integer> connectionsInUse(boolean autoCommit, Map<String, Object> settings) {
    List<Integer> inUse = new ArrayList<>();
    try (HikariDataSource pool = db.pool(autoCommit)) {
      EntityManagerFactory factory = db.factory(pool, settings);
      EntityManager em = factory.createEntityManager();
      inUse.add(Database.inUse(pool));
      em.getTransaction().begin();
      inUse.add(Database.inUse(pool));
      em.find(Account.class, 1L);
      inUse.add(Database.inUse(pool));
      em.getTransaction().commit();
      inUse.add(Database.inUse(pool));
      em.close();
      assertEquals(0, Database.inUse(pool));
      factory.close();
    }
    System.out.println("RESULT open, begin, query, commit: " + inUse + " " + settings);
    return inUse;
  }
}
