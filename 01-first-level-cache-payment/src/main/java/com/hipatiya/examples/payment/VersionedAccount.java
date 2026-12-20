package com.hipatiya.examples.payment;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Version;

@Entity
public class VersionedAccount {

  @Id
  private Long id;

  /** In minor units (cents), so there is no rounding. */
  private long balance;

  @Version
  private int version;

  protected VersionedAccount() {}

  public VersionedAccount(Long id, long balance) {
    this.id = id;
    this.balance = balance;
  }

  public void withdraw(long amount) {
    if (balance < amount) {
      throw new InsufficientFundsException(balance, amount);
    }
    balance -= amount;
  }

  public long getBalance() {
    return balance;
  }
}
