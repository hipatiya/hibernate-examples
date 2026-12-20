package com.hipatiya.examples.threads;

import org.springframework.transaction.event.TransactionalEventListener;

/** Starts the background work only after the order is committed. */
public class InvoiceListener {

  private final Invoices invoices;

  public InvoiceListener(Invoices invoices) {
    this.invoices = invoices;
  }

  @TransactionalEventListener // AFTER_COMMIT is the default phase
  public void on(OrderPlaced event) {
    invoices.issue(event.orderId());
  }
}
