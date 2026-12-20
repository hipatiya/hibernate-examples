package com.hipatiya.examples.orders;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** The same table, with the default @ManyToOne, which is eager. */
@Entity
@Table(name = "orders")
public class OrderWithEagerCustomer {

  @Id
  private Long id;

  @ManyToOne
  @JoinColumn(name = "customer_id")
  private Customer customer;

  protected OrderWithEagerCustomer() {}

  public Customer getCustomer() {
    return customer;
  }
}
