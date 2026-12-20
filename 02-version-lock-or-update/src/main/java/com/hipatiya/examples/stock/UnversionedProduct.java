package com.hipatiya.examples.stock;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/** The same product without a version field: nothing notices when two orders overwrite each other. */
@Entity
public class UnversionedProduct {

  @Id
  private Long id;

  private int stock;

  protected UnversionedProduct() {}

  public UnversionedProduct(Long id, int stock) {
    this.id = id;
    this.stock = stock;
  }

  public void decreaseStock(int quantity) {
    if (stock < quantity) {
      throw new OutOfStockException();
    }
    stock -= quantity;
  }

  public int getStock() {
    return stock;
  }
}
