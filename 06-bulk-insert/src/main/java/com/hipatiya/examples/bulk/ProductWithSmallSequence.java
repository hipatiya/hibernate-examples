package com.hipatiya.examples.bulk;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;

/** The same, but one sequence call per row. */
@Entity
public class ProductWithSmallSequence {

  @Id
  @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "small_seq")
  @SequenceGenerator(name = "small_seq", sequenceName = "small_seq", allocationSize = 1)
  private Long id;

  private String name;

  /** In minor units (cents), so there is no rounding. */
  private long price;

  protected ProductWithSmallSequence() {}

  public ProductWithSmallSequence(String name, long price) {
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
