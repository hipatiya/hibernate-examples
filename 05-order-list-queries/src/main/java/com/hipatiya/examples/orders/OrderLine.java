package com.hipatiya.examples.orders;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

@Entity
public class OrderLine {

  @Id
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "order_id")
  private Order order;

  private String product;

  /** In minor units (cents), so there is no rounding. */
  private long price;

  protected OrderLine() {}

  public OrderLine(Long id, Order order, String product, long price) {
    this.id = id;
    this.order = order;
    this.product = product;
    this.price = price;
  }

  public long getPrice() {
    return price;
  }
}
