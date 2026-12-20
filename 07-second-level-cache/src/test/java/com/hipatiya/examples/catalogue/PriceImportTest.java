package com.hipatiya.examples.catalogue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.hipatiya.examples.catalogue.Database.Instance;
import jakarta.persistence.EntityManager;
import jakarta.persistence.RollbackException;
import java.io.IOException;
import java.sql.Statement;
import java.util.Map;
import org.hibernate.Session;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A price import with plain JDBC: the version, the moment to clear the cache, and what still shows the old price. */
class PriceImportTest {

  private static Database db;

  @BeforeAll
  static void start() {
    db = new Database();
  }

  @AfterAll
  static void stop() throws IOException {
    db.close();
  }

  @BeforeEach
  void priceIs100() {
    db.jdbc("truncate Product, VersionedProduct");
    db.jdbc("insert into Product (id, category, name, price) values (1, 1, 'P1', 100)");
    db.jdbc("insert into VersionedProduct (id, category, name, price, version) values (1, 1, 'P1', 100, 0)");
  }

  @Test
  void versionDoesNotHelpIfTheImportLeavesItAlone() {
    try (Instance shop = db.instance()) {
      shop.run(em -> em.find(VersionedProduct.class, 1L));
      db.jdbc("update VersionedProduct set price = 120 where id = 1");
      shop.run(em -> em.find(VersionedProduct.class, 1L).rename("new"));
      assertEquals(100, versionedPrice(), "the old price is back, and there was no error");
    }
  }

  @Test
  void theOldCopyIsRefusedIfTheImportMovesTheVersion() {
    try (Instance shop = db.instance()) {
      shop.run(em -> em.find(VersionedProduct.class, 1L));
      db.jdbc("update VersionedProduct set price = 120, version = version + 1 where id = 1");
      assertThrows(
          RollbackException.class, () -> shop.run(em -> em.find(VersionedProduct.class, 1L).rename("new")));
      assertEquals(120, versionedPrice());
    }
  }

  private static long versionedPrice() {
    return db.number("select price from VersionedProduct where id = 1");
  }

  /** A page view between clearing the cache and the commit puts the old price back into the cache. */
  @Test
  void clearTheCacheAfterTheCommit() {
    assertEquals(100, pageAfterTheImport(false));
    priceIs100();
    assertEquals(120, pageAfterTheImport(true));
  }

  private static long pageAfterTheImport(boolean clearAfterTheCommit) {
    try (Instance shop = db.instance()) {
      shop.price(1);
      PriceImport prices = new PriceImport(shop.factory);
      EntityManager em = shop.factory.createEntityManager();
      em.getTransaction().begin();
      em.unwrap(Session.class)
          .doWork(
              connection -> {
                try (Statement statement = connection.createStatement()) {
                  statement.executeUpdate(SecondLevelCacheTest.NEW_PRICE);
                }
              });
      if (!clearAfterTheCommit) {
        prices.clearCache();
      }
      shop.price(1);
      em.getTransaction().commit();
      if (clearAfterTheCommit) {
        prices.clearCache();
      }
      em.close();
      return shop.price(1);
    }
  }

  @Test
  void refreshReadsTheTable() {
    try (Instance shop = db.instance()) {
      shop.price(1);
      db.jdbc(SecondLevelCacheTest.NEW_PRICE);
      shop.run(
          em -> {
            Product product = em.find(Product.class, 1L);
            assertEquals(100, product.getPrice());
            em.refresh(product);
            assertEquals(120, product.getPrice());
          });
    }
  }

  /** Products expire after 2 seconds here, cached query results never do. */
  @Test
  void theQueryRegionNeedsItsOwnLimit() throws Exception {
    try (Instance shop = db.instance("ehcache-query-region-without-limit.xml", Map.of())) {
      shop.run(em -> new Catalogue(em).cachedPage(Product.class, 1));
      db.jdbc(SecondLevelCacheTest.NEW_PRICE);
      long deadline = System.nanoTime() + 20_000_000_000L;
      while (shop.price(1) == 100 && System.nanoTime() < deadline) {
        Thread.sleep(50);
      }
      assertEquals(120, shop.price(1));
      // Hibernate 5.6 caches only the ids of the list, and reads the products again
      boolean hibernate5 = org.hibernate.Version.getVersionString().startsWith("5.");
      long inTheList = shop.call(em -> new Catalogue(em).cachedPage(Product.class, 1).get(0).getPrice());
      assertEquals(hibernate5 ? 120 : 100, inTheList);
    }
  }
}
