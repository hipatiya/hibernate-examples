package com.hipatiya.examples.boundary;

import jakarta.persistence.LockModeType;
import java.util.UUID;

public class Payments {

  private final Transactions transactions;
  private final Bank bank;

  public Payments(Transactions transactions, Bank bank) {
    this.transactions = transactions;
    this.bank = bank;
  }

  /** Broken: the connection and the row lock are held for as long as the bank takes to answer. */
  public void payInOneTransaction(UUID paymentId, Long accountId, long amount) {
    transactions.run(em -> {
      Account account = em.find(Account.class, accountId, LockModeType.PESSIMISTIC_WRITE);
      account.withdraw(amount);
      if (bank.transfer(paymentId, amount) == Bank.Answer.REJECTED) {
        throw new IllegalStateException("the bank rejected the payment");
      }
      em.persist(new Payment(paymentId, accountId, amount, Payment.Status.COMPLETED));
    });
  }

  /** Two short transactions. Nothing is held while we wait for the bank. */
  public void payInTwoTransactions(UUID paymentId, Long accountId, long amount) {
    transactions.run(em -> {
      Account account = em.find(Account.class, accountId, LockModeType.PESSIMISTIC_WRITE);
      account.withdraw(amount);
      em.persist(new Payment(paymentId, accountId, amount, Payment.Status.PENDING));
    });

    Bank.Answer answer = bank.transfer(paymentId, amount);

    finish(paymentId, answer);
  }

  /** Also called by the job that asks the bank about payments left PENDING. */
  public void finish(UUID paymentId, Bank.Answer answer) {
    transactions.run(em -> {
      Payment payment = em.find(Payment.class, paymentId, LockModeType.PESSIMISTIC_WRITE);
      if (payment.getStatus() != Payment.Status.PENDING) {
        return;
      }
      if (answer == Bank.Answer.ACCEPTED) {
        payment.complete();
      } else {
        payment.reject();
        em.find(Account.class, payment.getAccountId(), LockModeType.PESSIMISTIC_WRITE)
            .deposit(payment.getAmount());
      }
    });
  }
}
