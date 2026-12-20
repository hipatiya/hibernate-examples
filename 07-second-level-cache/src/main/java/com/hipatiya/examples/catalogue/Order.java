package com.hipatiya.examples.catalogue;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "orders")
public class Order {

  @Id
  private Long id;

  private Long productId;
  private long price;

  protected Order() {}

  public Order(Long id, Long productId, long price) {
    this.id = id;
    this.productId = productId;
    this.price = price;
  }

  public long getPrice() {
    return price;
  }
}
