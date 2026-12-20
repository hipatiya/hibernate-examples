package com.hipatiya.examples.payment;

/** Stands for the slow part of a payment: a call to another service. */
@FunctionalInterface
public interface FraudCheck {

  void verify(Account account, long amount);
}
