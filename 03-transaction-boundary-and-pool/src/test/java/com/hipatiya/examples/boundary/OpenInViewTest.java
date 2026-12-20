package com.hipatiya.examples.boundary;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.SpringVersion;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.ServletWebRequest;

/**
 * A request that runs a short transaction and then calls the bank. Uses Spring's own open-in-view interceptor and
 * transaction manager.
 */
class OpenInViewTest {

  private static Database db;

  @BeforeAll
  static void start() {
    db = new Database();
    System.out.println(
        "Spring " + SpringVersion.getVersion() + ", Hibernate " + org.hibernate.Version.getVersionString());
  }

  @AfterAll
  static void stop() throws IOException {
    db.close();
  }

  @Test
  void withoutOpenInViewTheConnectionIsFreeDuringTheBankCall() {
    assertEquals(0, connectionsInUseDuringTheBankCall(false, true));
  }

  @Test
  void withOpenInViewTheConnectionIsHeldUntilTheRequestEnds() {
    assertEquals(1, connectionsInUseDuringTheBankCall(true, true));
  }

  /** prepareConnection is on by default; it is what makes Spring ask Hibernate to hold the connection. */
  @Test
  void openInViewWithoutPrepareConnection() {
    assertEquals(0, connectionsInUseDuringTheBankCall(true, false));
  }

  private static int connectionsInUseDuringTheBankCall(boolean openInView, boolean prepareConnection) {
    HibernateJpaVendorAdapter hibernate = new HibernateJpaVendorAdapter();
    hibernate.setPrepareConnection(prepareConnection);
    LocalContainerEntityManagerFactoryBean factoryBean = new LocalContainerEntityManagerFactoryBean();
    try (HikariDataSource pool = db.pool(true)) {
      factoryBean.setDataSource(pool);
      factoryBean.setJpaVendorAdapter(hibernate);
      factoryBean.setPackagesToScan("com.hipatiya.examples.boundary");
      factoryBean.afterPropertiesSet();
      EntityManagerFactory factory = factoryBean.getObject();

      OpenEntityManagerInViewInterceptor interceptor = new OpenEntityManagerInViewInterceptor();
      interceptor.setEntityManagerFactory(factory);
      ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest());
      if (openInView) {
        interceptor.preHandle(request);
        assertEquals(0, Database.inUse(pool)); // an open EntityManager alone takes nothing
      }

      new TransactionTemplate(new JpaTransactionManager(factory))
          .executeWithoutResult(
              status -> EntityManagerFactoryUtils.getTransactionalEntityManager(factory).find(Account.class, 1L));
      // the transaction is committed; this is where the bank would be called
      int inUse = Database.inUse(pool);

      if (openInView) {
        interceptor.postHandle(request, null);
        interceptor.afterCompletion(request, null);
      }
      assertEquals(0, Database.inUse(pool));
      System.out.println(
          "RESULT open-in-view=" + openInView + ", prepareConnection=" + prepareConnection
              + ", handling mode=" + factory.getProperties().get("hibernate.connection.handling_mode")
              + ": " + inUse + " in use during the bank call");
      factoryBean.destroy();
      return inUse;
    }
  }
}
