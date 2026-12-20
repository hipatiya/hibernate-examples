package com.hipatiya.examples.boundary;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** The split payment and the pool settings with Spring's transactions. There is no open-in-view here. */
class SpringTransactionsTest {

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
  void withoutAnOuterTransactionThePaymentStaysPending() {
    assertEquals("held=0 payment=PENDING balance=50", payAndTimeOut(false, TransactionDefinition.PROPAGATION_REQUIRED));
  }

  /** The first part joins the caller's transaction, so the timeout rolls it back as well. */
  @Test
  void anOuterTransactionUndoesTheSplit() {
    assertEquals("held=1 payment=null balance=100", payAndTimeOut(true, TransactionDefinition.PROPAGATION_REQUIRED));
  }

  /** The row survives, but the caller's connection is held while we wait for the bank. */
  @Test
  void requiresNewKeepsTheRowButNotTheConnection() {
    assertEquals(
        "held=1 payment=PENDING balance=50", payAndTimeOut(true, TransactionDefinition.PROPAGATION_REQUIRES_NEW));
  }

  private static String payAndTimeOut(boolean outer, int propagation) {
    StringBuilder result = new StringBuilder();
    withSpring(
        true,
        Map.of(),
        (pool, factory) -> {
          sql(pool, "truncate account, payment");
          sql(pool, "insert into account (id, balance) values (1, 100)");
          JpaTransactionManager manager = new JpaTransactionManager(factory);
          TransactionTemplate firstPart = new TransactionTemplate(manager);
          firstPart.setPropagationBehavior(propagation);
          Runnable pay =
              () -> {
                firstPart.executeWithoutResult(
                    status -> {
                      EntityManager em = EntityManagerFactoryUtils.getTransactionalEntityManager(factory);
                      em.find(Account.class, 1L).withdraw(50);
                      em.persist(new Payment(UUID.randomUUID(), 1L, 50, Payment.Status.PENDING));
                    });
                result.append("held=").append(Database.inUse(pool));
                throw new BankTimeoutException();
              };
          try {
            if (outer) {
              new TransactionTemplate(manager).executeWithoutResult(status -> pay.run());
            } else {
              pay.run();
            }
          } catch (BankTimeoutException e) {
            // the bank did not answer
          }
          result.append(" payment=").append(sql(pool, "select status from payment"));
          result.append(" balance=").append(sql(pool, "select balance from account where id = 1"));
        });
    return result.toString();
  }

  /** For a read-only transaction Spring prepares the connection at begin, so the setting does not delay it. */
  @Test
  void readOnlyTransactionsTakeTheConnectionAtBegin() {
    withSpring(
        false,
        Map.of("hibernate.connection.provider_disables_autocommit", "true"),
        (pool, factory) -> {
          TransactionTemplate transaction = new TransactionTemplate(new JpaTransactionManager(factory));
          transaction.executeWithoutResult(status -> assertEquals(0, Database.inUse(pool)));
          transaction.setReadOnly(true);
          transaction.executeWithoutResult(status -> assertEquals(1, Database.inUse(pool)));
        });
  }

  @Test
  void plainJdbcWithoutATransactionLosesItsRowWhenThePoolTurnsAutocommitOff() {
    for (boolean autoCommit : new boolean[] {true, false}) {
      try (HikariDataSource pool = db.pool(autoCommit)) {
        int id = autoCommit ? 500 : 501;
        assertEquals("updated 1", sql(pool, "insert into account (id, balance) values (" + id + ", 1)"));
        assertEquals(autoCommit ? "1" : "0", sql(pool, "select count(*) from account where id = " + id));
      }
    }
  }

  private static void withSpring(
      boolean autoCommit, Map<String, Object> jpa, BiConsumer<HikariDataSource, EntityManagerFactory> work) {
    LocalContainerEntityManagerFactoryBean bean = new LocalContainerEntityManagerFactoryBean();
    try (HikariDataSource pool = db.pool(autoCommit)) {
      bean.setDataSource(pool);
      bean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
      bean.setPackagesToScan("com.hipatiya.examples.boundary");
      bean.setJpaPropertyMap(jpa);
      bean.afterPropertiesSet();
      work.accept(pool, bean.getObject());
      bean.destroy();
    }
  }

  /** Plain JDBC, without a transaction. */
  private static String sql(HikariDataSource pool, String sql) {
    try (Connection connection = pool.getConnection();
        Statement statement = connection.createStatement()) {
      if (!statement.execute(sql)) {
        return "updated " + statement.getUpdateCount();
      }
      ResultSet rows = statement.getResultSet();
      return rows.next() ? rows.getString(1) : null;
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
  }
}
