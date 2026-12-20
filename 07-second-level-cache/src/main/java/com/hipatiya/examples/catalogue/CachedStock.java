package com.hipatiya.examples.catalogue;

import jakarta.persistence.Cacheable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;

/** What not to do: the number that decides whether we can sell, in the cache. */
@Entity
@Cacheable
@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
public class CachedStock {

  @Id
  private Long productId;

  private int units;

  protected CachedStock() {}

  public CachedStock(Long productId, int units) {
    this.productId = productId;
    this.units = units;
  }

  public int getUnits() {
    return units;
  }

  public boolean sellOne() {
    if (units < 1) {
      return false;
    }
    units--;
    return true;
  }
}
