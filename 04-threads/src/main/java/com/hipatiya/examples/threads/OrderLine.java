package com.hipatiya.examples.threads;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

@Entity
public class OrderLine {

  @Id
  private Long id;

  private String product;

  protected OrderLine() {}

  OrderLine(Long id, String product) {
    this.id = id;
    this.product = product;
  }

  public String getProduct() {
    return product;
  }
}
