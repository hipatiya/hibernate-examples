package com.hipatiya.examples.bulk;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.hibernate.SessionFactory;
import org.hibernate.StatelessSession;
import org.postgresql.ds.PGSimpleDataSource;

/** A throwaway PostgreSQL and the number of round trips the driver makes to it. */
final class Database implements AutoCloseable {

  private final EmbeddedPostgres postgres;

  Database() {
    try {
      postgres = EmbeddedPostgres.start();
    } catch (IOException e) {
      throw new IllegalStateException("PostgreSQL did not start", e);
    }
    EntityManagerFactory schema = factory(Map.of("hibernate.hbm2ddl.auto", "create"));
    // Hibernate calls a brand-new sequence once more than usual; get that out of the way
    run(
        schema,
        em -> {
          for (String sequence : new String[] {"product_seq", "product_seq", "small_seq"}) {
            em.createNativeQuery("select nextval('" + sequence + "')").getSingleResult();
          }
        });
    schema.close();
  }

  EntityManagerFactory factory(Map<String, Object> extra) {
    return factory(extra, false);
  }

  EntityManagerFactory factory(Map<String, Object> extra, boolean rewriteBatchedInserts) {
    PGSimpleDataSource source = (PGSimpleDataSource) postgres.getPostgresDatabase();
    source.setSocketFactory(CountingSocketFactory.class.getName());
    source.setReWriteBatchedInserts(rewriteBatchedInserts);
    Map<String, Object> settings = new HashMap<>(extra);
    settings.put("jakarta.persistence.nonJtaDataSource", source);
    return Persistence.createEntityManagerFactory("bulk", settings);
  }

  static void run(EntityManagerFactory factory, Consumer<EntityManager> work) {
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

  /** Round trips of the work, with everything flushed but without the commit. */
  static int roundTrips(String name, EntityManagerFactory factory, Consumer<EntityManager> work) {
    int[] trips = new int[1];
    run(
        factory,
        em -> {
          int before = CountingSocketFactory.ROUND_TRIPS.get();
          work.accept(em);
          em.flush();
          trips[0] = CountingSocketFactory.ROUND_TRIPS.get() - before;
        });
    System.out.println("RESULT " + name + ": " + trips[0] + " round trips");
    return trips[0];
  }

  /** The same for a stateless session. It sends its last batch at commit, so the one trip of the commit is taken off. */
  static int statelessRoundTrips(String name, EntityManagerFactory factory, Consumer<StatelessSession> work) {
    StatelessSession session = factory.unwrap(SessionFactory.class).openStatelessSession();
    try {
      session.beginTransaction();
      int before = CountingSocketFactory.ROUND_TRIPS.get();
      work.accept(session);
      session.getTransaction().commit();
      int trips = CountingSocketFactory.ROUND_TRIPS.get() - before - 1;
      System.out.println("RESULT " + name + ": " + trips + " round trips");
      return trips;
    } finally {
      session.close();
    }
  }

  @Override
  public void close() throws IOException {
    postgres.close();
  }
}
