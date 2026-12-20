package com.hipatiya.examples.boundary;

public class InsufficientFundsException extends RuntimeException {

  public InsufficientFundsException() {
    super("insufficient funds");
  }
}
