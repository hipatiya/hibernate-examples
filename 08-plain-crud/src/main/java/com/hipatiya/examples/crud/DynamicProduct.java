package com.hipatiya.examples.crud;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.annotations.DynamicUpdate;

/** The same product, but an update writes only the columns that changed. */
@Entity
@DynamicUpdate
public class DynamicProduct {

  @Id
  private Long id;

  private String name;
  private long price;
  private long discount;

  @Column(columnDefinition = "text")
  private String description;

  protected DynamicProduct() {}

  public DynamicProduct(Long id, String name, long price, long discount, String description) {
    this.id = id;
    this.name = name;
    this.price = price;
    this.discount = discount;
    this.description = description;
  }

  public String getName() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
  }

  public long getPrice() {
    return price;
  }

  public void setPrice(long price) {
    this.price = price;
  }

  public long getDiscount() {
    return discount;
  }

  public void setDiscount(long discount) {
    this.discount = discount;
  }

  public String getDescription() {
    return description;
  }
}
