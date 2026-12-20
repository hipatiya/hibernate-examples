package com.hipatiya.examples.catalogue;

import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.EntityManager;
import java.util.Map;

/** Writes an order with the price of the product. */
public class Checkout {

  private final EntityManager em;

  public Checkout(EntityManager em) {
    this.em = em;
  }

  /** Takes the price from wherever find() gets it, which may be the cache. */
  public void placeWithCachedPrice(Long orderId, Long productId) {
    Product product = em.find(Product.class, productId);
    em.persist(new Order(orderId, productId, product.getPrice()));
  }

  /** Skips the cache and reads the price from the table. */
  public void placeWithCurrentPrice(Long orderId, Long productId) {
    Product product =
        em.find(
            Product.class,
            productId,
            Map.of("jakarta.persistence.cache.retrieveMode", CacheRetrieveMode.BYPASS));
    em.persist(new Order(orderId, productId, product.getPrice()));
  }
}
