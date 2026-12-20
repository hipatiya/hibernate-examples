package com.hipatiya.examples.threads;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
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
  }

  HikariDataSource pool() {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(postgres.getJdbcUrl("postgres", "postgres"));
    config.setMaximumPoolSize(POOL_SIZE);
    config.setConnectionTimeout(250); // the default is 30 seconds; the tests should not wait that long
    HikariDataSource pool = new HikariDataSource(config);
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    while (pool.getHikariPoolMXBean().getTotalConnections() < POOL_SIZE) {
      if (System.nanoTime() > deadline) {
        throw new IllegalStateException("the pool did not fill up");
      }
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
    }
    return pool;
  }

  static int inUse(HikariDataSource pool) {
    return pool.getHikariPoolMXBean().getActiveConnections();
  }

  @Override
  public void close() throws IOException {
    postgres.close();
  }
}
