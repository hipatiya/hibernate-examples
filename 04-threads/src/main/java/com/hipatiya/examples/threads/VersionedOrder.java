package com.hipatiya.examples.threads;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Version;

/** The same order with a version column. */
@Entity
public class VersionedOrder {

  @Id
  private Long id;

  @Version
  private long version;

  private String invoiceNumber;

  private boolean cancelled;

  protected VersionedOrder() {}

  public VersionedOrder(Long id) {
    this.id = id;
  }

  public Long getId() {
    return id;
  }

  public String getInvoiceNumber() {
    return invoiceNumber;
  }

  public void setInvoiceNumber(String invoiceNumber) {
    this.invoiceNumber = invoiceNumber;
  }

  public boolean isCancelled() {
    return cancelled;
  }

  public void cancel() {
    cancelled = true;
  }
}
