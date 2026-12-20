package com.hipatiya.examples.bulk;

import org.hibernate.SessionFactory;
import org.hibernate.StatelessSession;

/** The same import without a persistence context, so there is nothing to clear. */
public class StatelessImport {

  private final SessionFactory sessionFactory;

  public StatelessImport(SessionFactory sessionFactory) {
    this.sessionFactory = sessionFactory;
  }

  public void importAll(Iterable<ProductRow> rows) {
    try (StatelessSession session = sessionFactory.openStatelessSession()) {
      session.beginTransaction();
      session.setJdbcBatchSize(50); // required on Hibernate 7
      for (ProductRow row : rows) {
        session.insert(new Product(row.name(), row.price()));
      }
      session.getTransaction().commit();
    }
  }
}
