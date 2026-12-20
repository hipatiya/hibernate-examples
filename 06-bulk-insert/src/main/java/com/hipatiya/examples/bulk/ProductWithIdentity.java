package com.hipatiya.examples.bulk;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

/** The database makes the id during the insert. */
@Entity
public class ProductWithIdentity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  private String name;

  /** In minor units (cents), so there is no rounding. */
  private long price;

  protected ProductWithIdentity() {}

  public ProductWithIdentity(String name, long price) {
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
