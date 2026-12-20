package com.hipatiya.examples.stock;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceException;

/** Runs the order again after a version conflict, each time with a new EntityManager and a new transaction. */
public class RetryingCheckout {

  private final EntityManagerFactory factory;
  private final Pricing pricing;
  private final int maxAttempts;

  public RetryingCheckout(EntityManagerFactory factory, Pricing pricing, int maxAttempts) {
    this.factory = factory;
    this.pricing = pricing;
    this.maxAttempts = maxAttempts;
  }

  public void buy(Long productId, int quantity) {
    for (int attempt = 1; ; attempt++) {
      try {
        buyOnce(productId, quantity);
        return;
      } catch (PersistenceException e) {
        if (!isVersionConflict(e) || attempt == maxAttempts) {
          throw e;
        }
      }
    }
  }

  private void buyOnce(Long productId, int quantity) {
    EntityManager em = factory.createEntityManager();
    try {
      em.getTransaction().begin();
      new Orders(em, pricing).buyWithVersion(productId, quantity);
      em.getTransaction().commit();
    } finally {
      if (em.getTransaction().isActive()) {
        em.getTransaction().rollback();
      }
      em.close();
    }
  }

  /** Depending on how Hibernate was started, commit() may wrap the conflict in a RollbackException. */
  static boolean isVersionConflict(PersistenceException e) {
    return e instanceof OptimisticLockException || e.getCause() instanceof OptimisticLockException;
  }
}
