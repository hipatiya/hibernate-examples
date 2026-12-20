package com.hipatiya.examples.threads;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/** The smallest Spring setup with @Async and @Transactional. No Spring Boot. */
@Configuration
@EnableAsync
@EnableTransactionManagement
class App implements AsyncConfigurer {

  static Database database;

  /** Errors of @Async methods that return void. Spring only logs them by default; the caller never sees them. */
  static final List<Throwable> UNCAUGHT = new CopyOnWriteArrayList<>();

  static final AtomicInteger STARTED = new AtomicInteger();
  static final AtomicInteger FINISHED = new AtomicInteger();

  @Override
  public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
    return (e, method, args) -> UNCAUGHT.add(e);
  }

  @Bean
  HikariDataSource pool() {
    return database.pool();
  }

  @Bean
  LocalContainerEntityManagerFactoryBean entityManagerFactory(HikariDataSource pool) {
    LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(pool);
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setPackagesToScan("com.hipatiya.examples.threads");
    factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create"));
    return factory;
  }

  @Bean
  JpaTransactionManager transactionManager(EntityManagerFactory factory) {
    return new JpaTransactionManager(factory);
  }

  @Bean
  ThreadPoolTaskExecutor taskExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(2);
    executor.setThreadNamePrefix("async-");
    // Counts exactly. ThreadPoolExecutor's own counters are approximate and can miss a task that is just starting.
    executor.setTaskDecorator(
        task -> {
          STARTED.incrementAndGet();
          return () -> {
            try {
              task.run();
            } finally {
              FINISHED.incrementAndGet();
            }
          };
        });
    return executor;
  }

  @Bean
  Invoices invoices() {
    return new Invoices();
  }

  @Bean
  InvoiceListener invoiceListener(Invoices invoices) {
    return new InvoiceListener(invoices);
  }
}
