package com.hipatiya.examples.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceException;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The account holds 100. We read it, another transaction withdraws 80 and commits, then we try to withdraw 50. The
 * only correct outcome is a rejection and a final balance of 20.
 */
class FirstLevelCacheTest {

  private static final Long ID = 1L;
  private static Database db;

  @BeforeAll
  static void start() {
    db = new Database();
    System.out.println(
        "Hibernate "
            + org.hibernate.Version.getVersionString()
            + ", "
            + db.call(em -> em.createNativeQuery("select version()").getSingleResult()));
  }

  @AfterAll
  static void stop() throws IOException {
    db.close();
  }

  @BeforeEach
  void accountHolds100() {
    db.run(
        em -> {
          em.createNativeQuery("truncate table account, versionedaccount").executeUpdate();
          em.persist(new Account(ID, 100));
          em.persist(new VersionedAccount(ID, 100));
        });
    db.sql.clear();
  }

  @Test
  void lateLockLosesTheOtherPayment() {
    db.run(em -> new Payments(em, (account, amount) -> otherPaymentWithdraws80()).withdrawWithLateLock(ID, 50));
    print("late lock");
    assertEquals(50, balanceInDatabase(), "130 left an account that held 100");
  }

  @Test
  void lockFirstRejectsThePayment() {
    otherPaymentWithdraws80();
    db.sql.clear();
    assertThrows(
        InsufficientFundsException.class,
        () -> db.run(em -> new Payments(em, (account, amount) -> {}).withdrawWithLockFirst(ID, 50)));
    print("lock first");
    assertEquals(20, balanceInDatabase());
  }

  @Test
  void refreshRejectsThePayment() {
    assertThrows(
        InsufficientFundsException.class,
        () ->
            db.run(
                em ->
                    new Payments(em, (account, amount) -> otherPaymentWithdraws80())
                        .withdrawWithRefresh(ID, 50)));
    print("refresh");
    assertEquals(20, balanceInDatabase());
  }

  static Stream<Named<BiConsumer<EntityManager, Account>>> lockAfterRead() {
    return Stream.of(
        Named.of("find", (em, account) -> em.find(Account.class, ID, LockModeType.PESSIMISTIC_WRITE)),
        Named.of("lock", (em, account) -> em.lock(account, LockModeType.PESSIMISTIC_WRITE)),
        Named.of(
            "query",
            (em, account) ->
                em.createQuery("select a from Account a where a.id = :id", Account.class)
                    .setParameter("id", ID)
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .getSingleResult()));
  }

  @ParameterizedTest
  @MethodSource
  void lockAfterRead(BiConsumer<EntityManager, Account> lock) {
    db.run(
        em -> {
          Account account = em.find(Account.class, ID);
          otherPaymentWithdraws80();
          db.sql.clear();

          lock.accept(em, account);

          assertTrue(db.sql.get(0).contains("for "), "the row is locked");
          assertEquals(100, account.getBalance(), "but the entity still has the old balance");
          account.withdraw(50);
        });
    assertEquals(50, balanceInDatabase(), "the other withdrawal is gone");
  }

  @Test
  void lockOnFirstReadWaitsForTheOtherPayment() throws Exception {
    CompletableFuture<Long> seen;
    EntityManager other = db.factory.createEntityManager();
    try {
      other.getTransaction().begin();
      other.find(Account.class, ID, LockModeType.PESSIMISTIC_WRITE).withdraw(80);
      other.flush();

      seen =
          CompletableFuture.supplyAsync(
              () -> db.call(em -> em.find(Account.class, ID, LockModeType.PESSIMISTIC_WRITE).getBalance()));
      waitUntilBlocked();
      other.getTransaction().commit();
    } finally {
      if (other.getTransaction().isActive()) {
        other.getTransaction().rollback();
      }
      other.close();
    }
    assertEquals(20L, seen.get(10, TimeUnit.SECONDS).longValue());
  }

  @Test
  void refreshDiscardsUnsavedChanges() {
    db.run(
        em -> {
          Account account = em.find(Account.class, ID);
          account.withdraw(30);
          em.refresh(account, LockModeType.PESSIMISTIC_WRITE);
          assertEquals(100, account.getBalance());
        });
    assertEquals(100, balanceInDatabase());
  }

  @Test
  void versionCatchesTheOldBalance() {
    PersistenceException e =
        assertThrows(
            PersistenceException.class,
            () ->
                db.run(
                    em -> {
                      VersionedAccount account = em.find(VersionedAccount.class, ID);
                      otherPaymentWithdraws80();
                      db.sql.clear();
                      assertEquals(100, account.getBalance());
                      account.withdraw(50);
                    }));
    print("version");
    // Depending on how Hibernate was started, commit() may wrap it in a RollbackException
    assertTrue(e instanceof OptimisticLockException || e.getCause() instanceof OptimisticLockException);
    long balance = db.call(em -> em.find(VersionedAccount.class, ID).getBalance());
    assertEquals(20, balance);
  }

  @Test
  void versionIsCheckedWhenLocking() {
    db.run(
        em -> {
          em.find(VersionedAccount.class, ID);
          otherPaymentWithdraws80();
          assertThrows(
              OptimisticLockException.class,
              () -> em.find(VersionedAccount.class, ID, LockModeType.PESSIMISTIC_WRITE));
          em.getTransaction().rollback();
          em.getTransaction().begin();
        });
  }

  @Test
  void conditionalUpdate() {
    db.run(
        em -> {
          Account account = em.find(Account.class, ID);
          otherPaymentWithdraws80();
          db.sql.clear();
          int updated = withdraw(em, 50);
          print("conditional update");
          assertEquals(0, updated, "not enough money, nothing changed");
          assertEquals(100, account.getBalance(), "the entity does not know about the update");
        });
    assertEquals(20, balanceInDatabase());
  }

  @Test
  void conditionalUpdateThatSucceedsLeavesTheEntityBehind() {
    db.run(
        em -> {
          Account account = em.find(Account.class, ID);
          assertEquals(1, withdraw(em, 50));
          assertEquals(100, account.getBalance());
        });
    assertEquals(50, balanceInDatabase());
  }

  @Test
  void scalarQueryBypassesTheEntity() {
    db.run(
        em -> {
          Account account = em.find(Account.class, ID);
          otherPaymentWithdraws80();
          long balance =
              em.createQuery("select a.balance from Account a where a.id = :id", Long.class)
                  .setParameter("id", ID)
                  .getSingleResult();
          assertEquals(20, balance);
          assertEquals(100, account.getBalance());
        });
  }

  /** What open-in-view does: one EntityManager for the whole request, several transactions inside it. */
  @Test
  void cacheOutlivesTheTransaction() {
    EntityManager em = db.factory.createEntityManager();
    try {
      em.getTransaction().begin();
      em.find(Account.class, ID);
      em.getTransaction().commit();

      otherPaymentWithdraws80();

      em.getTransaction().begin();
      Account account = em.find(Account.class, ID, LockModeType.PESSIMISTIC_WRITE);
      assertEquals(100, account.getBalance());
      em.getTransaction().rollback();
    } finally {
      em.close();
    }
  }

  private static int withdraw(EntityManager em, long amount) {
    return em.createQuery(
            "update Account a set a.balance = a.balance - :amount where a.id = :id and a.balance >= :amount")
        .setParameter("amount", amount)
        .setParameter("id", ID)
        .executeUpdate();
  }

  private static void otherPaymentWithdraws80() {
    db.run(
        em -> {
          em.find(Account.class, ID, LockModeType.PESSIMISTIC_WRITE).withdraw(80);
          em.find(VersionedAccount.class, ID).withdraw(80);
        });
  }

  private static long balanceInDatabase() {
    return db.call(em -> em.find(Account.class, ID).getBalance());
  }

  private static void waitUntilBlocked() throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (System.nanoTime() < deadline) {
      Number waiting =
          db.call(
              em ->
                  (Number)
                      em.createNativeQuery(
                              "select count(*) from pg_stat_activity"
                                  + " where datname = current_database() and wait_event_type = 'Lock'")
                          .getSingleResult());
      if (waiting.intValue() > 0) {
        return;
      }
      Thread.sleep(20);
    }
    throw new AssertionError("the second payment never waited for the lock");
  }

  private static void print(String title) {
    db.sql.forEach(statement -> System.out.println("[" + title + "] " + statement));
  }
}
