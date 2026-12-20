package com.hipatiya.examples.catalogue;

import jakarta.persistence.EntityManager;
import java.util.List;

/** The category page. */
public class Catalogue {

  private final EntityManager em;

  public Catalogue(EntityManager em) {
    this.em = em;
  }

  public <T> List<T> page(Class<T> type, int category) {
    return em.createQuery(
            "select p from " + type.getSimpleName() + " p where p.category = :category order by p.id", type)
        .setParameter("category", category)
        .getResultList();
  }

  /** The same query with its result in the query cache. */
  public <T> List<T> cachedPage(Class<T> type, int category) {
    return em.createQuery(
            "select p from " + type.getSimpleName() + " p where p.category = :category order by p.id", type)
        .setParameter("category", category)
        .setHint("org.hibernate.cacheable", true)
        .getResultList();
  }
}
