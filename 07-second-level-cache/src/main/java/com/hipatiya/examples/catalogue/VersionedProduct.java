package com.hipatiya.examples.catalogue;

import jakarta.persistence.Cacheable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Version;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;

@Entity
@Cacheable
@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
public class VersionedProduct {

  @Id
  private Long id;

  private int category;
  private String name;
  private long price;

  @Version
  private int version;

  protected VersionedProduct() {}

  public VersionedProduct(Long id, int category, String name, long price) {
    this.id = id;
    this.category = category;
    this.name = name;
    this.price = price;
  }

  public Long getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public void rename(String name) {
    this.name = name;
  }

  public long getPrice() {
    return price;
  }

  public void changePrice(long price) {
    this.price = price;
  }
}
