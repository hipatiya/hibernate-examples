package com.hipatiya.examples.boundary;

public class BankTimeoutException extends RuntimeException {

  public BankTimeoutException() {
    super("the bank did not answer");
  }
}
