package com.hipatiya.examples.boundary;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.util.function.Consumer;

/** One EntityManager and one transaction around a piece of work. */
public class Transactions {

  private final EntityManagerFactory factory;

  public Transactions(EntityManagerFactory factory) {
    this.factory = factory;
  }

  public void run(Consumer<EntityManager> work) {
    EntityManager em = factory.createEntityManager();
    try {
      em.getTransaction().begin();
      work.accept(em);
      em.getTransaction().commit();
    } finally {
      if (em.getTransaction().isActive()) {
        em.getTransaction().rollback();
      }
      em.close();
    }
  }
}
