package com.hipatiya.examples.bulk;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;

/** Ids come from a sequence, 50 at a time, so Hibernate knows them before the insert. */
@Entity
public class Product {

  @Id
  @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "product_seq")
  @SequenceGenerator(name = "product_seq", sequenceName = "product_seq", allocationSize = 50)
  private Long id;

  private String name;

  /** In minor units (cents), so there is no rounding. */
  private long price;

  protected Product() {}

  public Product(String name, long price) {
    this.name = name;
    this.price = price;
  }

  public Long getId() {
    return id;
  }

  public long getPrice() {
    return price;
  }

  public void setPrice(long price) {
    this.price = price;
  }
}
