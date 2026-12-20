package com.hipatiya.examples.boundary;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.util.UUID;

@Entity
public class Payment {

  public enum Status {
    /** The money has left the account, the bank has not answered yet. */
    PENDING,
    COMPLETED,
    REJECTED
  }

  @Id
  private UUID id;

  private Long accountId;
  private long amount;

  @Enumerated(EnumType.STRING)
  private Status status;

  protected Payment() {}

  public Payment(UUID id, Long accountId, long amount, Status status) {
    this.id = id;
    this.accountId = accountId;
    this.amount = amount;
    this.status = status;
  }

  public void complete() {
    status = Status.COMPLETED;
  }

  public void reject() {
    status = Status.REJECTED;
  }

  public Long getAccountId() {
    return accountId;
  }

  public long getAmount() {
    return amount;
  }

  public Status getStatus() {
    return status;
  }
}
