package com.hipatiya.examples.bulk;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;

@Entity
public class OrderLine {

  @Id
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY)
  private Order order;

  protected OrderLine() {}

  OrderLine(Long id, Order order) {
    this.id = id;
    this.order = order;
  }
}
