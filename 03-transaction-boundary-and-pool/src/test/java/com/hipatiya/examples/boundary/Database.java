package com.hipatiya.examples.boundary;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/** A throwaway PostgreSQL behind a HikariCP pool with 10 connections, which is HikariCP's default size. */
final class Database implements AutoCloseable {

  static final int POOL_SIZE = 10;

  private final EmbeddedPostgres postgres;

  Database() {
    try {
      postgres = EmbeddedPostgres.start();
    } catch (IOException e) {
      throw new IllegalStateException("PostgreSQL did not start", e);
    }
    try (HikariDataSource pool = pool(true)) {
      factory(pool, Map.of("hibernate.hbm2ddl.auto", "create")).close();
    }
  }

  HikariDataSource pool(boolean autoCommit) {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(postgres.getJdbcUrl("postgres", "postgres"));
    config.setMaximumPoolSize(POOL_SIZE);
    config.setAutoCommit(autoCommit);
    config.setConnectionTimeout(250); // the default is 30 seconds; the tests should not wait that long
    HikariDataSource pool = new HikariDataSource(config);
    waitUntilFull(pool);
    return pool;
  }

  /** HikariCP opens its connections in the background; the tests count them, so they start with a full pool. */
  private static void waitUntilFull(HikariDataSource pool) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    while (pool.getHikariPoolMXBean().getTotalConnections() < POOL_SIZE) {
      if (System.nanoTime() > deadline) {
        throw new IllegalStateException("the pool did not fill up");
      }
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
    }
  }

  EntityManagerFactory factory(HikariDataSource pool, Map<String, Object> extra) {
    Map<String, Object> settings = new HashMap<>(extra);
    settings.put("jakarta.persistence.nonJtaDataSource", pool);
    return Persistence.createEntityManagerFactory("payments", settings);
  }

  static int inUse(HikariDataSource pool) {
    return pool.getHikariPoolMXBean().getActiveConnections();
  }

  @Override
  public void close() throws IOException {
    postgres.close();
  }
}
