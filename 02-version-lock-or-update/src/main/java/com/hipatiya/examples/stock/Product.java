package com.hipatiya.examples.stock;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Version;

@Entity
public class Product {

  @Id
  private Long id;

  private int stock;

  @Version
  private int version;

  protected Product() {}

  public Product(Long id, int stock) {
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

  public int getVersion() {
    return version;
  }
}
