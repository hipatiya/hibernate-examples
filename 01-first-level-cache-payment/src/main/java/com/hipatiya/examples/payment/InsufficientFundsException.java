package com.hipatiya.examples.payment;

public class InsufficientFundsException extends RuntimeException {

  public InsufficientFundsException(long balance, long amount) {
    super("balance " + balance + " is less than " + amount);
  }
}
