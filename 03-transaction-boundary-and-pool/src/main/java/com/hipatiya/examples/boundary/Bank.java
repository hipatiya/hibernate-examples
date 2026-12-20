package com.hipatiya.examples.boundary;

import java.util.UUID;

/** A remote system: slow, and sometimes it does not answer at all. */
public interface Bank {

  enum Answer {
    ACCEPTED,
    REJECTED
  }

  /**
   * The payment id is the idempotency key: sending the same id again must not move the money twice.
   *
   * @throws BankTimeoutException when there is no answer. The money may or may not have moved.
   */
  Answer transfer(UUID paymentId, long amount);
}
