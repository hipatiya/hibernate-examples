package com.hipatiya.examples.boundary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceException;
import java.io.IOException;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** 10 payments from 10 different accounts are waiting for the bank. The pool has 10 connections. */
@Timeout(60)
class PaymentBoundaryTest {

  private static final int PAYMENTS = Database.POOL_SIZE;

  private static Database db;
  private static HikariDataSource pool;
  private static EntityManagerFactory factory;
  private static Transactions transactions;
  private static ExecutorService threads;

  @BeforeAll
  static void start() {
    db = new Database();
    pool = db.pool(true);
    factory = db.factory(pool, Map.of());
    transactions = new Transactions(factory);
    threads = Executors.newFixedThreadPool(PAYMENTS);
    transactions.run(
        em ->
            System.out.println(
                "Hibernate " + org.hibernate.Version.getVersionString() + ", "
                    + em.createNativeQuery("select version()").getSingleResult()));
  }

  @AfterAll
  static void stop() throws IOException {
    threads.shutdownNow();
    factory.close();
    pool.close();
    db.close();
  }

  @BeforeEach
  void everyAccountHolds100() {
    transactions.run(
        em -> {
          em.createNativeQuery("truncate table account, payment").executeUpdate();
          for (long id = 1; id <= PAYMENTS + 1; id++) {
            em.persist(new Account(id, 100));
          }
        });
  }

  // --- what the pool looks like while the bank is thinking

  @Test
  void oneTransactionEmptiesThePool() throws Exception {
    SlowBank bank = new SlowBank();
    Payments payments = new Payments(transactions, bank);
    List<Future<?>> running = payFromTenAccounts(id -> payments.payInOneTransaction(UUID.randomUUID(), id, 50));
    try {
      bank.waitForCalls();
      assertEquals(10, Database.inUse(pool));
      // someone who only wants to see the balance of an unrelated account
      PersistenceException e = assertThrows(PersistenceException.class, () -> balance(PAYMENTS + 1L));
      assertTrue(causedBy(e, SQLTransientConnectionException.class), () -> "unexpected cause: " + chain(e));
    } finally {
      bank.answer();
    }
    finish(running);
    assertEquals(0, Database.inUse(pool));
  }

  @Test
  void twoTransactionsLeaveThePoolFree() throws Exception {
    SlowBank bank = new SlowBank();
    Payments payments = new Payments(transactions, bank);
    List<Future<?>> running = payFromTenAccounts(id -> payments.payInTwoTransactions(UUID.randomUUID(), id, 50));
    try {
      bank.waitForCalls();
      assertEquals(0, Database.inUse(pool));
      assertEquals(100, balance(PAYMENTS + 1L));
    } finally {
      bank.answer();
    }
    finish(running);
    for (long id = 1; id <= PAYMENTS; id++) {
      assertEquals(50, balance(id));
    }
  }

  // --- what is left behind when something goes wrong

  @Test
  void rollbackDoesNotBringTheMoneyBack() {
    UUID id = UUID.randomUUID();
    AtomicInteger sent = new AtomicInteger();
    Bank bank =
        (paymentId, amount) -> {
          sent.addAndGet((int) amount);
          throw new BankTimeoutException(); // the bank did the transfer, the answer got lost
        };
    assertThrows(
        BankTimeoutException.class, () -> new Payments(transactions, bank).payInOneTransaction(id, 1L, 50));

    assertEquals(50, sent.get());
    assertEquals(100, balance(1L));
    assertNull(status(id)); // no trace of the payment
  }

  @Test
  void withTwoTransactionsTheUnknownPaymentStaysPending() {
    UUID id = UUID.randomUUID();
    Bank bank =
        (paymentId, amount) -> {
          throw new BankTimeoutException();
        };
    Payments payments = new Payments(transactions, bank);
    assertThrows(BankTimeoutException.class, () -> payments.payInTwoTransactions(id, 1L, 50));

    assertEquals(Payment.Status.PENDING, status(id));
    assertEquals(50, balance(1L)); // set aside: it cannot be spent twice

    payments.finish(id, Bank.Answer.ACCEPTED); // what we learn when we ask the bank later
    payments.finish(id, Bank.Answer.REJECTED); // a late, contradictory answer changes nothing
    assertEquals(Payment.Status.COMPLETED, status(id));
    assertEquals(50, balance(1L));
  }

  @Test
  void rejectedPaymentGivesTheMoneyBackOnce() {
    UUID id = UUID.randomUUID();
    Payments payments = new Payments(transactions, (paymentId, amount) -> Bank.Answer.REJECTED);
    payments.payInTwoTransactions(id, 1L, 50);
    payments.finish(id, Bank.Answer.REJECTED);

    assertEquals(Payment.Status.REJECTED, status(id));
    assertEquals(100, balance(1L));
  }

  @Test
  void theSameMoneyCannotBeSpentWhileTheBankIsThinking() {
    Payments payments =
        new Payments(
            transactions,
            (paymentId, amount) -> {
              assertThrows(
                  InsufficientFundsException.class,
                  () ->
                      new Payments(transactions, (other, otherAmount) -> Bank.Answer.ACCEPTED)
                          .payInTwoTransactions(UUID.randomUUID(), 1L, 80));
              return Bank.Answer.ACCEPTED;
            });
    payments.payInTwoTransactions(UUID.randomUUID(), 1L, 50);
    assertEquals(50, balance(1L));
  }

  // --- helpers

  private interface Pay {
    void from(Long accountId);
  }

  private static List<Future<?>> payFromTenAccounts(Pay pay) {
    List<Future<?>> running = new ArrayList<>();
    for (long id = 1; id <= PAYMENTS; id++) {
      long accountId = id;
      running.add(threads.submit(() -> pay.from(accountId)));
    }
    return running;
  }

  private static void finish(List<Future<?>> running) throws Exception {
    for (Future<?> payment : running) {
      payment.get(30, TimeUnit.SECONDS);
    }
  }

  private static long balance(Long accountId) {
    long[] balance = new long[1];
    transactions.run(em -> balance[0] = em.find(Account.class, accountId).getBalance());
    return balance[0];
  }

  private static Payment.Status status(UUID id) {
    Payment.Status[] status = new Payment.Status[1];
    transactions.run(
        em -> {
          Payment payment = em.find(Payment.class, id);
          status[0] = payment == null ? null : payment.getStatus();
        });
    return status[0];
  }

  private static boolean causedBy(Throwable e, Class<?> type) {
    while (e != null && !type.isInstance(e)) {
      e = e.getCause();
    }
    return e != null;
  }

  private static String chain(Throwable e) {
    return e == null ? "" : e.getClass().getName() + ": " + e.getMessage() + " <- " + chain(e.getCause());
  }

  /** Answers nobody until the test says so. */
  private static final class SlowBank implements Bank {

    private final CountDownLatch called = new CountDownLatch(PAYMENTS);
    private final CountDownLatch answer = new CountDownLatch(1);

    @Override
    public Answer transfer(UUID paymentId, long amount) {
      called.countDown();
      await(answer);
      return Answer.ACCEPTED;
    }

    void waitForCalls() {
      await(called);
    }

    void answer() {
      answer.countDown();
    }

    private static void await(CountDownLatch latch) {
      try {
        assertTrue(latch.await(30, TimeUnit.SECONDS));
      } catch (InterruptedException e) {
        throw new IllegalStateException(e);
      }
    }
  }
}
