package com.hipatiya.examples.crud;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/** A throwaway PostgreSQL, a Spring context that runs on it and the SQL that Hibernate sends. */
final class Database implements AutoCloseable {

  final List<String> sql = new CopyOnWriteArrayList<>();
  final EntityManagerFactory factory;
  private final EmbeddedPostgres postgres;
  private final HikariDataSource pool;
  private final AnnotationConfigApplicationContext context;

  @EnableTransactionManagement(proxyTargetClass = true)
  static class Transactions {}

  Database() {
    try {
      postgres = EmbeddedPostgres.start();
    } catch (IOException e) {
      throw new IllegalStateException("PostgreSQL did not start", e);
    }
    PGSimpleDataSource source = (PGSimpleDataSource) postgres.getPostgresDatabase();
    source.setSocketFactory(CountingSocketFactory.class.getName());
    HikariConfig config = new HikariConfig();
    config.setDataSource(source);
    config.setMaximumPoolSize(3);
    pool = new HikariDataSource(config);

    StatementInspector recorder =
        statement -> {
          sql.add(statement);
          return statement;
        };
    context = new AnnotationConfigApplicationContext();
    context.register(Transactions.class);
    context.registerBean(
        LocalContainerEntityManagerFactoryBean.class,
        () -> {
          LocalContainerEntityManagerFactoryBean bean = new LocalContainerEntityManagerFactoryBean();
          bean.setDataSource(pool);
          bean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
          bean.setPackagesToScan("com.hipatiya.examples.crud");
          bean.setJpaPropertyMap(
              Map.of(
                  "hibernate.hbm2ddl.auto", "create",
                  "hibernate.session_factory.statement_inspector", recorder));
          return bean;
        });
    context.registerBean(
        PlatformTransactionManager.class,
        () -> new JpaTransactionManager(context.getBean(EntityManagerFactory.class)));
    context.registerBean(ProductPage.class);
    context.refresh();
    factory = context.getBean(EntityManagerFactory.class);
  }

  /** The real bean, with Spring's transaction proxy around it. */
  ProductPage page() {
    return context.getBean(ProductPage.class);
  }

  /** Runs in a new EntityManager and its own transaction, so nothing is left over from an earlier one. */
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

  /** The statements the work sends. */
  List<String> statements(Runnable work) {
    int before = sql.size();
    work.run();
    return List.copyOf(sql.subList(before, sql.size()));
  }

  void jdbc(String statement) {
    try (Connection connection = pool.getConnection();
        Statement jdbc = connection.createStatement()) {
      jdbc.execute(statement);
    } catch (SQLException e) {
      throw new IllegalStateException(statement, e);
    }
  }

  String value(String query) {
    try (Connection connection = pool.getConnection();
        Statement jdbc = connection.createStatement();
        var rows = jdbc.executeQuery(query)) {
      rows.next();
      return rows.getString(1);
    } catch (SQLException e) {
      throw new IllegalStateException(query, e);
    }
  }

  @Override
  public void close() throws IOException {
    context.close();
    pool.close();
    postgres.close();
  }
}
