package com.hipatiya.examples.catalogue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hipatiya.examples.catalogue.Database.Instance;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.RollbackException;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import org.hibernate.query.NativeQuery;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Every product costs 100 and the new price is 120. An Instance stands in for one running copy of the application; each
 * has its own cache, and every read below uses a new EntityManager unless it says otherwise.
 */
class SecondLevelCacheTest {

  static final String NEW_PRICE = "update Product set price = 120 where id = 1";
  static final boolean HIBERNATE_5 = org.hibernate.Version.getVersionString().startsWith("5.");

  static Database db;

  @BeforeAll
  static void start() {
    db = new Database();
    System.out.println("Hibernate " + org.hibernate.Version.getVersionString());
  }

  @AfterAll
  static void stop() throws Exception {
    db.close();
  }

  @BeforeEach
  void data() {
    db.jdbc("truncate Product, VersionedProduct, ProductWithStock, Stock, CachedStock, orders");
    db.jdbc("insert into Product (id, category, name, price) select i, 1, 'P' || i, 100 from generate_series(1, 20) i");
    db.jdbc(
        "insert into VersionedProduct (id, category, name, price, version)"
            + " select i, 1, 'P' || i, 100, 0 from generate_series(1, 20) i");
    db.jdbc(
        "insert into ProductWithStock (id, category, name, price, stock)"
            + " select i, 1, 'P' || i, 100, 1000 from generate_series(1, 20) i");
    db.jdbc("insert into Stock (productId, units) select i, 1000 from generate_series(1, 20) i");
    db.jdbc("insert into CachedStock (productId, units) values (1, 1)");
  }

  static void result(String name, Object value) {
    System.out.println("RESULT " + name + ": " + value);
  }

  // --- what it saves

  @Test
  void aThousandPagesOfTwentyProducts() {
    assertEquals(1000, productPages("false"));
    assertEquals(20, productPages("true"));
  }

  private int productPages(String cache) {
    try (Instance app = db.instance("ehcache.xml", Map.of("hibernate.cache.use_second_level_cache", cache))) {
      int queries =
          app.statements(
              () -> {
                for (int i = 0; i < 1000; i++) {
                  app.price(1 + i % 20);
                }
              });
      assertEquals(cache.equals("true") ? 980 : 0, app.statistics().getSecondLevelCacheHitCount());
      result("1000 product pages, cache " + cache, queries + " queries");
      return queries;
    }
  }

  @Test
  void anOrdinaryQueryStillGoesToTheDatabase() {
    try (Instance app = db.instance()) {
      app.run(em -> new Catalogue(em).page(Product.class, 1));
      assertEquals(20, app.entries(Product.class));
      assertEquals(1, app.statements(() -> app.run(em -> new Catalogue(em).page(Product.class, 1))));
    }
  }

  @Test
  void instancesDoNotShareTheirCache() {
    try (Instance one = db.instance();
        Instance two = db.instance()) {
      one.price(1);
      assertEquals(1, one.entries(Product.class));
      assertEquals(0, two.entries(Product.class));
    }
  }

  // --- who changed the price?

  /** Product 1 and 2 and a versioned product are in the cache, then something changes. */
  private void afterChange(String name, Consumer<Instance> change, long shown, int queries, int neighbour, int otherEntity) {
    try (Instance app = db.instance()) {
      app.price(1);
      app.price(2);
      app.run(em -> em.find(VersionedProduct.class, 1L));
      change.accept(app);
      int before = app.sql.size();
      long price = app.price(1);
      int sent = app.sql.size() - before;
      int second = app.statements(() -> app.price(2));
      int other = app.statements(() -> app.run(em -> em.find(VersionedProduct.class, 1L)));
      result(name, "shows " + price + " with " + sent + " queries; product 2: " + second + "; another entity: " + other);
      assertEquals(shown, price);
      assertEquals(queries, sent);
      assertEquals(neighbour, second);
      assertEquals(otherEntity, other);
    }
  }

  @Test
  void changedThroughTheEntity() {
    afterChange("entity", a -> a.run(em -> em.find(Product.class, 1L).changePrice(120)), 120, 0, 0, 0);
  }

  @Test
  void changedWithJpqlEmptiesTheProducts() {
    afterChange(
        "JPQL update",
        a -> a.run(em -> em.createQuery("update Product p set p.price = 120 where p.id = 1").executeUpdate()),
        120, 1, 1, 0);
  }

  @Test
  void changedWithNativeSqlEmptiesTheWholeCache() {
    afterChange("native SQL", a -> a.run(em -> em.createNativeQuery(NEW_PRICE).executeUpdate()), 120, 1, 1, 1);
  }

  @Test
  void nativeSqlOnAnUnrelatedTableEmptiesItToo() {
    String sale = "update Stock set units = 5 where productId = 1";
    afterChange("native SQL, unrelated table", a -> a.run(em -> em.createNativeQuery(sale).executeUpdate()), 100, 1, 1, 1);
    afterChange(
        "native SQL, entity named",
        a ->
            a.run(
                em ->
                    em.createNativeQuery(sale)
                        .unwrap(NativeQuery.class)
                        .addSynchronizedEntityClass(Stock.class)
                        .executeUpdate()),
        100, 0, 0, 0);
  }

  @Test
  void changedWithJdbcIsNotSeen() {
    afterChange("plain JDBC", a -> db.jdbc(NEW_PRICE), 100, 0, 0, 0);
  }

  @Test
  void changedInAnotherInstanceIsNotSeen() {
    afterChange("another instance", a -> changePriceInAnotherInstance(), 100, 0, 0, 0);
    assertEquals(120, db.number("select price from Product where id = 1"));
  }

  private static void changePriceInAnotherInstance() {
    try (Instance admin = db.instance()) {
      admin.run(em -> em.find(Product.class, 1L).changePrice(120));
    }
  }

  @Test
  void evictAfterJdbc() {
    afterChange(
        "plain JDBC, then evict",
        a -> {
          db.jdbc(NEW_PRICE);
          a.factory.getCache().evict(Product.class, 1L);
        },
        120, 1, 0, 0);
  }

  @Test
  void theListAndTheProductPageDisagree() {
    try (Instance app = db.instance()) {
      app.price(1);
      db.jdbc(NEW_PRICE);
      long inTheList = app.call(em -> new Catalogue(em).page(Product.class, 1).get(0).getPrice());
      result("list and product page", inTheList + " and " + app.price(1));
      assertEquals(120, inTheList);
      assertEquals(100, app.price(1));
    }
  }

  // --- money

  @Test
  void orderWithTheCachedPrice() {
    try (Instance shop = db.instance()) {
      shop.price(1);
      changePriceInAnotherInstance();
      shop.run(em -> new Checkout(em).placeWithCachedPrice(1L, 1L));
      assertEquals(100, db.number("select price from orders where id = 1"));
    }
  }

  @Test
  void orderWithTheCurrentPrice() {
    try (Instance shop = db.instance()) {
      shop.price(1);
      changePriceInAnotherInstance();
      shop.run(em -> new Checkout(em).placeWithCurrentPrice(1L, 1L));
      assertEquals(120, db.number("select price from orders where id = 1"));
      // the old copy is still in the cache
      assertEquals(100, shop.price(1));
      shop.sql.forEach(System.out::println);
    }
  }

  @Test
  void bypassDoesNotHelpIfTheProductIsAlreadyLoaded() {
    try (Instance shop = db.instance()) {
      shop.price(1);
      changePriceInAnotherInstance();
      shop.run(
          em -> {
            em.find(Product.class, 1L);
            new Checkout(em).placeWithCurrentPrice(1L, 1L);
          });
      assertEquals(100, db.number("select price from orders where id = 1"));
    }
  }

  // --- saving an old copy

  @Test
  void renamingAnOldCopyPutsTheOldPriceBack() {
    try (Instance shop = db.instance()) {
      shop.price(1);
      changePriceInAnotherInstance();
      assertEquals(120, db.number("select price from Product where id = 1"));
      shop.run(em -> em.find(Product.class, 1L).rename("new name"));
      assertEquals(100, db.number("select price from Product where id = 1"));
    }
  }

  @Test
  void versionCatchesTheOldCopyAndTheSecondAttemptWorks() {
    try (Instance shop = db.instance();
        Instance admin = db.instance()) {
      shop.run(em -> em.find(VersionedProduct.class, 1L));
      admin.run(em -> em.find(VersionedProduct.class, 1L).changePrice(120));
      Consumer<EntityManager> rename = em -> em.find(VersionedProduct.class, 1L).rename("new name");

      RollbackException refused = assertThrows(RollbackException.class, () -> shop.run(rename));
      assertInstanceOf(OptimisticLockException.class, refused.getCause());
      assertEquals(120, db.number("select price from VersionedProduct where id = 1"));

      // the refused save also got rid of the old copy in the cache
      long nowSees = shop.call(em -> em.find(VersionedProduct.class, 1L).getPrice());
      assertEquals(120, nowSees);
      shop.run(rename);
      assertEquals(120, db.number("select price from VersionedProduct where id = 1"));
      assertEquals(1, db.number("select count(*) from VersionedProduct where id = 1 and name = 'new name'"));
    }
  }

  // --- the last unit

  /** One unit left, and both instances have it in their cache. Returns whether the second sale went through. */
  private boolean secondSale(Function<EntityManager, CachedStock> read) {
    try (Instance one = db.instance();
        Instance two = db.instance()) {
      one.run(em -> em.find(CachedStock.class, 1L));
      two.run(em -> em.find(CachedStock.class, 1L));
      boolean first = one.call(em -> read.apply(em).sellOne());
      assertTrue(first);
      return two.call(em -> read.apply(em).sellOne());
    }
  }

  @Test
  void cachedStockSellsTheLastUnitTwice() {
    assertTrue(secondSale(em -> em.find(CachedStock.class, 1L)));
  }

  @Test
  void readingWithALockGoesToTheDatabase() {
    assertFalse(secondSale(em -> em.find(CachedStock.class, 1L, LockModeType.PESSIMISTIC_WRITE)));
  }

  @Test
  void lockingAfterTheReadIsTooLate() {
    assertTrue(
        secondSale(
            em -> {
              CachedStock stock = em.find(CachedStock.class, 1L);
              em.lock(stock, LockModeType.PESSIMISTIC_WRITE);
              return stock;
            }));
  }

  // --- query cache

  private int secondView(Class<?> type) {
    try (Instance app = db.instance()) {
      assertEquals(1, app.statements(() -> app.run(em -> new Catalogue(em).cachedPage(type, 1))));
      int queries = app.statements(() -> app.run(em -> new Catalogue(em).cachedPage(type, 1)));
      assertEquals(1, app.statistics().getQueryCacheHitCount());
      result("cached category page again, " + type.getSimpleName(), queries + " queries");
      return queries;
    }
  }

  @Test
  void cachedQueryOfEntitiesThatAreNotCached() {
    assertEquals(0, secondView(Product.class));
    // 5.6 keeps only the ids in the query cache and loads the rest one by one
    assertEquals(HIBERNATE_5 ? 20 : 0, secondView(UncachedProduct.class));
  }

  private long categoryPages(String name, Class<?> type, String sale) {
    try (Instance app = db.instance()) {
      for (int i = 0; i < 100; i++) {
        app.run(em -> new Catalogue(em).cachedPage(type, 1));
        if (sale != null) {
          app.run(em -> em.createQuery(sale).executeUpdate());
        }
      }
      long queries = app.sql.stream().filter(s -> s.startsWith("select")).count();
      result("100 category pages, " + name, queries + " queries");
      return queries;
    }
  }

  @Test
  void aSaleBetweenEveryTwoCategoryPages() {
    String fromProduct = "update ProductWithStock p set p.stock = p.stock - 1 where p.id = 1";
    String fromStock = "update Stock s set s.units = s.units - 1 where s.productId = 1";
    assertEquals(1, categoryPages("no sales", ProductWithStock.class, null));
    assertEquals(100, categoryPages("stock in the product table", ProductWithStock.class, fromProduct));
    assertEquals(1, categoryPages("stock in its own table", Product.class, fromStock));
  }

  @Test
  void theQueryCacheDoesNotSeeJdbcEither() {
    try (Instance app = db.instance()) {
      app.run(em -> new Catalogue(em).cachedPage(Product.class, 1));
      db.jdbc(NEW_PRICE);
      long shown = app.call(em -> new Catalogue(em).cachedPage(Product.class, 1).get(0).getPrice());
      assertEquals(100, shown);
    }
  }

  /** The price in the cached category list after a JDBC update and then the given eviction. */
  private long listAfter(String name, Consumer<Instance> evict) {
    data();
    try (Instance app = db.instance()) {
      app.run(em -> new Catalogue(em).cachedPage(Product.class, 1));
      db.jdbc(NEW_PRICE);
      evict.accept(app);
      int before = app.sql.size();
      long shown = app.call(em -> new Catalogue(em).cachedPage(Product.class, 1).get(0).getPrice());
      result("cached list after JDBC and " + name, shown + " with " + (app.sql.size() - before) + " queries");
      assertEquals(120, app.price(1));
      return shown;
    }
  }

  @Test
  void whatClearsTheCachedList() {
    // neither of the two JPA calls clears the query cache; 5.6 gets away with it because it keeps only the ids there
    long old = HIBERNATE_5 ? 120 : 100;
    assertEquals(old, listAfter("evict(Product.class)", a -> a.factory.getCache().evict(Product.class)));
    assertEquals(old, listAfter("evictAll()", a -> a.factory.getCache().evictAll()));
    assertEquals(120, listAfter("evictAllRegions()", a -> new PriceImport(a.factory).clearCache()));
  }

  // --- limits

  private int entriesAfter5000Products(String cacheConfig) {
    try (Instance app =
        db.instance(cacheConfig, Map.of("hibernate.javax.cache.missing_cache_strategy", "create-warn"))) {
      app.run(em -> new Catalogue(em).page(Product.class, 1));
      app.run(em -> new Catalogue(em).page(Product.class, 2));
      int entries = app.entries(Product.class);
      result("5000 products, " + cacheConfig, entries + " kept");
      return entries;
    }
  }

  @Test
  void aRegionThatIsNotConfiguredHasNoLimitAndNoExpiry() {
    db.jdbc("insert into Product (id, category, name, price) select i, 2, 'P' || i, 100 from generate_series(21, 5000) i");
    assertEquals(1000, entriesAfter5000Products("ehcache.xml"));
    assertEquals(5000, entriesAfter5000Products("ehcache-empty.xml"));
    try (Instance app =
        db.instance("ehcache-empty.xml", Map.of("hibernate.javax.cache.missing_cache_strategy", "create-warn"))) {
      var configuration =
          app.caches
              .getCache(Product.class.getName())
              .getConfiguration(javax.cache.configuration.CompleteConfiguration.class);
      assertInstanceOf(
          javax.cache.expiry.EternalExpiryPolicy.class,
          ((javax.cache.configuration.CompleteConfiguration<?, ?>) configuration).getExpiryPolicyFactory().create());
    }
  }

  @Test
  void failStopsTheApplicationWhenARegionIsNotConfigured() {
    assertThrows(RuntimeException.class, () -> db.instance("ehcache-empty.xml", Map.of()));
  }

  @Test
  void theOldPriceLivesUntilTheEntryExpires() throws Exception {
    try (Instance app = db.instance("ehcache-short.xml", Map.of())) {
      app.price(1);
      db.jdbc(NEW_PRICE);
      assertEquals(100, app.price(1));
      long deadline = System.nanoTime() + 20_000_000_000L;
      while (app.price(1) == 100 && System.nanoTime() < deadline) {
        Thread.sleep(50);
      }
      assertEquals(120, app.price(1));
    }
  }
}
