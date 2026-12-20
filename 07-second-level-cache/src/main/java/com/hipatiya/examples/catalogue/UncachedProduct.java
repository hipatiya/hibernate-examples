package com.hipatiya.examples.catalogue;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** The same table as Product, but not in the cache. */
@Entity
@Table(name = "Product")
public class UncachedProduct {

  @Id
  private Long id;

  private int category;
  private String name;
  private long price;

  protected UncachedProduct() {}

  public UncachedProduct(Long id, int category, String name, long price) {
    this.id = id;
    this.category = category;
    this.name = name;
    this.price = price;
  }

  public String getName() {
    return name;
  }

  public long getPrice() {
    return price;
  }
}
