package com.hipatiya.examples.payment;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

public class Payments {

  private final EntityManager em;
  private final FraudCheck fraudCheck;

  public Payments(EntityManager em, FraudCheck fraudCheck) {
    this.em = em;
    this.fraudCheck = fraudCheck;
  }

  /** Broken: the lock is taken, but the balance is the one read before the fraud check. */
  public void withdrawWithLateLock(Long accountId, long amount) {
    Account account = em.find(Account.class, accountId);
    fraudCheck.verify(account, amount);

    em.find(Account.class, accountId, LockModeType.PESSIMISTIC_WRITE);
    account.withdraw(amount);
  }

  /** Fine when nothing slow happens between the read and the withdrawal. */
  public void withdrawWithLockFirst(Long accountId, long amount) {
    Account account = em.find(Account.class, accountId, LockModeType.PESSIMISTIC_WRITE);
    account.withdraw(amount);
  }

  /** Fine when the account was already loaded: lock the row and read it again in one statement. */
  public void withdrawWithRefresh(Long accountId, long amount) {
    Account account = em.find(Account.class, accountId);
    fraudCheck.verify(account, amount);

    em.refresh(account, LockModeType.PESSIMISTIC_WRITE);
    account.withdraw(amount);
  }
}
