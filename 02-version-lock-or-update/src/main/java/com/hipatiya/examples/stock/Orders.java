package com.hipatiya.examples.stock;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

/** Four ways to take items out of stock. The caller opens and commits the transaction. */
public class Orders {

  private final EntityManager em;
  private final Pricing pricing;

  public Orders(EntityManager em, Pricing pricing) {
    this.em = em;
    this.pricing = pricing;
  }

  /** Broken: everyone who reads 10 writes 9. */
  public void buyUnprotected(Long productId, int quantity) {
    UnversionedProduct product = em.find(UnversionedProduct.class, productId);
    pricing.quote(productId, quantity);
    product.decreaseStock(quantity);
  }

  /** Same code, but the entity has a version: all but one of the overlapping orders fail at commit. */
  public void buyWithVersion(Long productId, int quantity) {
    Product product = em.find(Product.class, productId);
    pricing.quote(productId, quantity);
    product.decreaseStock(quantity);
  }

  /** Orders for the same product wait for each other here. */
  public void buyWithLock(Long productId, int quantity) {
    pricing.quote(productId, quantity);
    Product product = em.find(Product.class, productId, LockModeType.PESSIMISTIC_WRITE);
    product.decreaseStock(quantity);
  }

  /** The database checks the stock and writes it in one statement. */
  public void buyWithConditionalUpdate(Long productId, int quantity) {
    pricing.quote(productId, quantity);
    int updated =
        em.createQuery(
                "update Product p"
                    + " set p.stock = p.stock - :quantity, p.version = p.version + 1"
                    + " where p.id = :id and p.stock >= :quantity")
            .setParameter("quantity", quantity)
            .setParameter("id", productId)
            .executeUpdate();
    if (updated == 0) {
      throw new OutOfStockException();
    }
  }
}
