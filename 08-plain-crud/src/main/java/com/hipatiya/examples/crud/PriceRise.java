package com.hipatiya.examples.crud;

import jakarta.persistence.EntityManager;

/** Raises every price by 10%. */
public class PriceRise {

  private final EntityManager em;

  public PriceRise(EntityManager em) {
    this.em = em;
  }

  public void oneByOne() {
    em.createQuery("select p from VersionedProduct p", VersionedProduct.class)
        .getResultList()
        .forEach(p -> p.setPrice(p.getPrice() * 110 / 100));
  }

  /** One statement, but @Version does not move, so an edit form that is already open does not notice the new price. */
  public int inOneStatement() {
    return em.createQuery("update VersionedProduct p set p.price = p.price * 110 / 100").executeUpdate();
  }

  /** Moves the version as well. */
  public int inOneStatementWithVersion() {
    return em.createQuery(
            "update VersionedProduct p set p.price = p.price * 110 / 100,"
                + " p.version = p.version + 1")
        .executeUpdate();
  }
}
