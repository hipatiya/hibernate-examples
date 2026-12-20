package com.hipatiya.examples.payment;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import org.hibernate.cfg.Configuration;
import org.hibernate.resource.jdbc.spi.StatementInspector;

/** A throwaway PostgreSQL, an EntityManagerFactory on top of it and the SQL that Hibernate sends. */
final class Database implements AutoCloseable {

  final List<String> sql = new CopyOnWriteArrayList<>();
  final EntityManagerFactory factory;
  private final EmbeddedPostgres postgres;

  Database() {
    try {
      postgres = EmbeddedPostgres.start();
    } catch (IOException e) {
      throw new IllegalStateException("PostgreSQL did not start", e);
    }
    Configuration configuration =
        new Configuration().addAnnotatedClass(Account.class).addAnnotatedClass(VersionedAccount.class);
    configuration.setProperty("hibernate.connection.url", postgres.getJdbcUrl("postgres", "postgres"));
    configuration.setProperty("hibernate.hbm2ddl.auto", "create");
    StatementInspector recorder =
        statement -> {
          sql.add(statement);
          return statement;
        };
    configuration.getProperties().put("hibernate.session_factory.statement_inspector", recorder);
    factory = configuration.buildSessionFactory();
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
