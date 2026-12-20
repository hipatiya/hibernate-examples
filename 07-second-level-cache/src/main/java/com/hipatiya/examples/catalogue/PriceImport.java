package com.hipatiya.examples.catalogue;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;

/** What to do after prices were changed with plain JDBC. */
public class PriceImport {

  private final EntityManagerFactory emf;

  public PriceImport(EntityManagerFactory emf) {
    this.emf = emf;
  }

  /** Clears the entities and the cached query results, but only in this application. */
  public void clearCache() {
    emf.unwrap(SessionFactory.class).getCache().evictAllRegions();
  }
}
