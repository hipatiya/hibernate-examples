package com.hipatiya.examples.bulk;

import jakarta.persistence.EntityManager;

/** Needs hibernate.jdbc.batch_size=50; without it every row is a round trip of its own. */
public class ProductImport {

  static final int BATCH = 50;

  private final EntityManager em;

  public ProductImport(EntityManager em) {
    this.em = em;
  }

  public void importAll(Iterable<ProductRow> rows) {
    int count = 0;
    for (ProductRow row : rows) {
      em.persist(new Product(row.name(), row.price()));
      if (++count % BATCH == 0) {
        em.flush(); // send the inserts
        em.clear(); // forget the objects
      }
    }
  }
}
