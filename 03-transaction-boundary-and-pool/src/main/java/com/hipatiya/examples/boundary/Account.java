package com.hipatiya.examples.boundary;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

@Entity
public class Account {

  @Id
  private Long id;

  /** In minor units (cents), so there is no rounding. */
  private long balance;

  protected Account() {}

  public Account(Long id, long balance) {
    this.id = id;
    this.balance = balance;
  }

  public void withdraw(long amount) {
    if (balance < amount) {
      throw new InsufficientFundsException();
    }
    balance -= amount;
  }

  public void deposit(long amount) {
    balance += amount;
  }

  public long getBalance() {
    return balance;
  }
}
