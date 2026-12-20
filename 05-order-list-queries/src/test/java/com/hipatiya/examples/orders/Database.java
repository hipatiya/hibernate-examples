package com.hipatiya.examples.orders;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import org.hibernate.resource.jdbc.spi.StatementInspector;

/** A throwaway PostgreSQL, the SQL that Hibernate sends to it and the number of rows that come back. */
final class Database implements AutoCloseable {

  final List<String> sql = new CopyOnWriteArrayList<>();
  final RowCounter counter = new RowCounter();
  private final EmbeddedPostgres postgres;

  Database() {
    try {
      postgres = EmbeddedPostgres.start();
    } catch (IOException e) {
      throw new IllegalStateException("PostgreSQL did not start", e);
    }
  }

  EntityManagerFactory factory(Map<String, Object> extra) {
    StatementInspector recorder =
        statement -> {
          sql.add(statement);
          return statement;
        };
    Map<String, Object> settings = new HashMap<>();
    settings.put("jakarta.persistence.nonJtaDataSource", counter.wrap(postgres.getPostgresDatabase()));
    settings.put("hibernate.session_factory.statement_inspector", recorder);
    settings.putAll(extra);
    return Persistence.createEntityManagerFactory("orders", settings);
  }

  /** Runs in a new EntityManager, so nothing is left over from an earlier one. */
  static <R> R call(EntityManagerFactory factory, Function<EntityManager, R> work) {
    EntityManager em = factory.createEntityManager();
    try {
      em.getTransaction().begin();
      R result = work.apply(em);
      if (!em.getTransaction().getRollbackOnly()) {
        em.getTransaction().commit();
      }
      return result;
    } finally {
      if (em.getTransaction().isActive()) {
        em.getTransaction().rollback();
      }
      em.close();
    }
  }

  static void run(EntityManagerFactory factory, Consumer<EntityManager> work) {
    call(
        factory,
        em -> {
          work.accept(em);
          return null;
        });
  }

  @Override
  public void close() throws IOException {
    postgres.close();
  }
}
