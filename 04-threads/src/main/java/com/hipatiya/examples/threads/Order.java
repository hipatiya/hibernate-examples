package com.hipatiya.examples.threads;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "orders")
public class Order {

  @Id
  private Long id;

  private String invoiceNumber;

  private boolean cancelled;

  @OneToMany(cascade = CascadeType.PERSIST) // lazy, which is the default for @OneToMany
  @JoinColumn(name = "order_id")
  private List<OrderLine> lines = new ArrayList<>();

  protected Order() {}

  public Order(Long id, String... products) {
    this.id = id;
    for (int i = 0; i < products.length; i++) {
      lines.add(new OrderLine(id * 100 + i, products[i]));
    }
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

  public List<OrderLine> getLines() {
    return lines;
  }
}
