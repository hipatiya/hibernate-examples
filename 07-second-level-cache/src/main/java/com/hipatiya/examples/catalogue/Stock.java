package com.hipatiya.examples.catalogue;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/** Stock in its own table, not cached. */
@Entity
public class Stock {

  @Id
  private Long productId;

  private int units;

  protected Stock() {}

  public Stock(Long productId, int units) {
    this.productId = productId;
    this.units = units;
  }

  public int getUnits() {
    return units;
  }
}
