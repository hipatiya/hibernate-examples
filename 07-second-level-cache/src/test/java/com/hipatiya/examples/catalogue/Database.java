package com.hipatiya.examples.catalogue;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.cache.CacheManager;
import javax.cache.Caching;
import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.hibernate.stat.Statistics;

/** A throwaway PostgreSQL and application instances that share it, each with its own cache. */
final class Database implements AutoCloseable {

  private final EmbeddedPostgres postgres;

  Database() {
    try {
      postgres = EmbeddedPostgres.start();
    } catch (IOException e) {
      throw new IllegalStateException("PostgreSQL did not start", e);
    }
    new Instance("ehcache.xml", Map.of("hibernate.hbm2ddl.auto", "create")).close();
  }

  Instance instance() {
    return new Instance("ehcache.xml", Map.of());
  }

  Instance instance(String cacheConfig, Map<String, Object> extra) {
    return new Instance(cacheConfig, extra);
  }

  /** Changes the database without Hibernate. */
  void jdbc(String sql) {
    try (Connection connection = postgres.getPostgresDatabase().getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(sql);
    } catch (SQLException e) {
      throw new IllegalStateException(sql, e);
    }
  }

  long number(String sql) {
    try (Connection connection = postgres.getPostgresDatabase().getConnection();
        Statement statement = connection.createStatement();
        var rows = statement.executeQuery(sql)) {
      rows.next();
      return rows.getLong(1);
    } catch (SQLException e) {
      throw new IllegalStateException(sql, e);
    }
  }

  @Override
  public void close() throws IOException {
    postgres.close();
  }

  /** One running copy of the application: a session factory, its cache and the SQL it sends. */
  final class Instance implements AutoCloseable {

    final List<String> sql = new CopyOnWriteArrayList<>();
    final EntityManagerFactory factory;
    final CacheManager caches;
    private final HikariDataSource pool;

    private Instance(String cacheConfig, Map<String, Object> extra) {
      URL config = Database.class.getResource("/" + cacheConfig);
      try {
        // the provider keeps one manager per class loader; without a new one the instances would share their cache
        ClassLoader own = new URLClassLoader(new URL[0], Database.class.getClassLoader());
        caches =
            Caching.getCachingProvider("org.ehcache.jsr107.EhcacheCachingProvider")
                .getCacheManager(config.toURI(), own);
      } catch (URISyntaxException e) {
        throw new IllegalStateException(e);
      }
      StatementInspector recorder =
          statement -> {
            sql.add(statement);
            return statement;
          };
      HikariConfig poolConfig = new HikariConfig();
      poolConfig.setDataSource(postgres.getPostgresDatabase());
      poolConfig.setMaximumPoolSize(2);
      pool = new HikariDataSource(poolConfig);
      Map<String, Object> settings = new HashMap<>();
      settings.put("jakarta.persistence.nonJtaDataSource", pool);
      settings.put("hibernate.session_factory.statement_inspector", recorder);
      settings.put("hibernate.javax.cache.cache_manager", caches);
      settings.put("hibernate.generate_statistics", "true");
      settings.putAll(extra);
      try {
        factory = Persistence.createEntityManagerFactory("catalogue", settings);
      } catch (RuntimeException e) {
        pool.close();
        caches.close();
        throw e;
      }
    }

    Statistics statistics() {
      return factory.unwrap(SessionFactory.class).getStatistics();
    }

    /** Runs in a new EntityManager, so nothing is left over from an earlier one. */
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

    /** How many statements the work sends. */
    int statements(Runnable work) {
      int before = sql.size();
      work.run();
      return sql.size() - before;
    }

    long price(long id) {
      return call(em -> em.find(Product.class, id).getPrice());
    }

    int entries(Class<?> entity) {
      int[] count = new int[1];
      caches.getCache(entity.getName()).forEach(entry -> count[0]++);
      return count[0];
    }

    @Override
    public void close() {
      factory.close();
      caches.close();
      pool.close();
    }
  }
}
