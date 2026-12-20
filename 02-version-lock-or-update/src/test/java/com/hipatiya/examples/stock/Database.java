package com.hipatiya.examples.stock;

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

/** A throwaway PostgreSQL, an EntityManagerFactory on top of it and the SQL that Hibernate sends. */
final class Database implements AutoCloseable {

  final List<String> sql = new CopyOnWriteArrayList<>();
  final EntityManagerFactory factory;
  private final EmbeddedPostgres postgres;
  private final Map<String, Object> settings;

  Database() {
    try {
      postgres = EmbeddedPostgres.start();
    } catch (IOException e) {
      throw new IllegalStateException("PostgreSQL did not start", e);
    }
    StatementInspector recorder =
        statement -> {
          sql.add(statement);
          return statement;
        };
    settings =
        Map.of(
            "jakarta.persistence.jdbc.url", postgres.getJdbcUrl("postgres", "postgres"),
            "hibernate.hbm2ddl.auto", "create",
            "hibernate.connection.pool_size", "40",
            "hibernate.session_factory.statement_inspector", recorder);
    factory = Persistence.createEntityManagerFactory("stock", settings);
  }

  /** The same database with extra Hibernate settings. The caller closes it. */
  EntityManagerFactory factoryWith(Map<String, Object> extra) {
    Map<String, Object> all = new HashMap<>(settings);
    all.put("hibernate.hbm2ddl.auto", "none");
    all.putAll(extra);
    return Persistence.createEntityManagerFactory("stock", all);
  }

  <R> R call(Function<EntityManager, R> work) {
    EntityManager em = factory.createEntityManager();
    try {
      em.getTransaction().begin();
      R result = work.apply(em);
      em.getTransaction().commit();
      return result;
    } finally {
      if (em.getTransaction().isActive()) {
        em.getTransaction().rollback();
      }
      em.close();
    }
  }

  void run(Consumer<EntityManager> work) {
    call(
        em -> {
          work.accept(em);
          return null;
        });
  }

  @Override
  public void close() throws IOException {
    factory.close();
    postgres.close();
  }
}
