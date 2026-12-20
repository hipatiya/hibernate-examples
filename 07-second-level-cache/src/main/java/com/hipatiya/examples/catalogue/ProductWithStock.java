package com.hipatiya.examples.catalogue;

import jakarta.persistence.Cacheable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;

/** Price and stock in one table: every sale touches the catalogue. */
@Entity
@Cacheable
@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
public class ProductWithStock {

  @Id
  private Long id;

  private int category;
  private String name;
  private long price;
  private int stock;

  protected ProductWithStock() {}

  public ProductWithStock(Long id, int category, String name, long price, int stock) {
    this.id = id;
    this.category = category;
    this.name = name;
    this.price = price;
    this.stock = stock;
  }

  public long getPrice() {
    return price;
  }
}
