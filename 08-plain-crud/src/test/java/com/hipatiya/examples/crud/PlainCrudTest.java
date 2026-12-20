package com.hipatiya.examples.crud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.RollbackException;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.hibernate.Session;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.SpringVersion;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 1,000 products, each with price 100, discount 40 and a description of 5,000 characters. */
class PlainCrudTest {

  static Database db;

  @BeforeAll
  static void start() {
    db = new Database();
    System.out.println(
        "Hibernate " + org.hibernate.Version.getVersionString() + ", Spring " + SpringVersion.getVersion());
  }

  @AfterAll
  static void stop() throws Exception {
    db.close();
  }

  @BeforeEach
  void data() {
    for (String table : List.of("Product", "VersionedProduct", "DynamicProduct")) {
      boolean version = table.equals("VersionedProduct");
      db.jdbc("truncate " + table);
      db.jdbc(
          "insert into " + table + " (id, name, price, discount, description" + (version ? ", version)" : ")")
              + " select i, 'P' || i, 100, 40, repeat('x', 5000)" + (version ? ", 0" : "")
              + " from generate_series(1, 1000) i");
    }
  }

  static void result(String name, Object value) {
    System.out.println("RESULT " + name + ": " + value);
  }

  private static long price(Class<?> type) {
    return Long.parseLong(db.value("select price from " + type.getSimpleName() + " where id = 1"));
  }

  private static long updates(Consumer<EntityManager> work) {
    return db.statements(() -> db.run(work)).stream().filter(s -> s.startsWith("update")).count();
  }

  // --- nobody calls save

  @Test
  void showingThePriceWithVatChangesTheTable() {
    assertTrue(AopUtils.isAopProxy(db.page())); // without the proxy there would be no transaction
    assertEquals(120, db.page().showWithVat(1L).getPrice());
    assertEquals(120, price(Product.class));
    assertEquals(144, db.page().showWithVat(1L).getPrice());
    assertEquals(172, db.page().showWithVat(1L).getPrice());
    assertEquals(172, price(Product.class));
  }

  @Test
  void aReadOnlyTransactionDoesNotSaveTheChange() {
    for (int i = 0; i < 3; i++) {
      assertEquals(120, db.page().showWithVatReadOnly(1L).getPrice());
      assertEquals(100, price(Product.class));
    }
  }

  @Test
  void aRecordForTheScreen() {
    assertEquals(new ProductRow(1L, "P1", 120), db.page().show(1L));
    assertEquals(new ProductRow(1L, "P1", 120), db.page().show(1L));
    assertEquals(100, price(Product.class));
  }

  @Test
  void aReadOnlyTransactionRefusesAnUpdateStatement() {
    RuntimeException refused = assertThrows(RuntimeException.class, () -> db.page().updateInReadOnly(1L));
    Throwable cause = refused;
    while (cause.getCause() != null) {
      cause = cause.getCause();
    }
    result("update in a read-only transaction", cause.getMessage());
    assertTrue(cause.getMessage().contains("cannot execute UPDATE in a read-only transaction"));
  }

  @Test
  void theReadOnlyHint() {
    db.run(
        em ->
            em.createQuery("select p from Product p where p.id = 1", Product.class)
                .setHint("org.hibernate.readOnly", true)
                .getSingleResult()
                .setPrice(999));
    db.run(em -> em.find(Product.class, 1L, Map.of("org.hibernate.readOnly", true)).setPrice(999));
    assertEquals(100, price(Product.class));
  }

  @Test
  void theUpdateCanGoBeforeTheCommit() {
    List<String> sent =
        db.statements(
            () ->
                db.run(
                    em -> {
                      em.find(Product.class, 1L).setPrice(120);
                      em.createQuery("select count(p) from Product p", Long.class).getSingleResult();
                    }));
    assertEquals(3, sent.size());
    assertTrue(sent.get(1).startsWith("update"));
  }

  // --- what an update writes

  @Test
  void onlyARealChangeIsWritten() {
    assertEquals(0, updates(em -> em.find(Product.class, 1L)));
    assertEquals(0, updates(em -> em.find(Product.class, 1L).setName("P1")));
    assertEquals(
        0,
        updates(
            em -> {
              Product product = em.find(Product.class, 1L);
              product.setPrice(120);
              product.setPrice(100);
            }));
    assertEquals(1, updates(em -> em.find(Product.class, 1L).setName("new")));
  }

  @Test
  void theColumnsOfTheUpdate() {
    String all = db.statements(() -> db.run(em -> em.find(Product.class, 1L).setName("new"))).get(1);
    String changed = db.statements(() -> db.run(em -> em.find(DynamicProduct.class, 1L).setName("new"))).get(1);
    result("update", all);
    result("update with @DynamicUpdate", changed);
    assertTrue(all.contains("description=") && all.contains("price="));
    assertFalse(changed.contains("description=") || changed.contains("price="));
  }

  // --- the edit form

  @Test
  void mergeClearsTheFieldTheFormDoesNotHave() {
    db.run(em -> new ProductEdit(em).merge(1L, new ProductForm("new", 100, 40)));
    assertEquals("t", db.value("select description is null from Product where id = 1"));
  }

  @Test
  void findAndSetKeepsIt() {
    db.run(em -> new ProductEdit(em).apply(1L, new ProductForm("new", 100, 40)));
    assertEquals("new", db.value("select name from Product where id = 1"));
    assertEquals("5000", db.value("select length(description) from Product where id = 1"));
  }

  // --- two people edit the same product: one sets the price to 50, the other the discount to 60

  private <T> String twoEditors(Class<T> type, Consumer<T> first, Consumer<T> second) {
    EntityManager one = db.factory.createEntityManager();
    EntityManager two = db.factory.createEntityManager();
    try {
      one.getTransaction().begin();
      two.getTransaction().begin();
      T seenByOne = one.find(type, 1L);
      T seenByTwo = two.find(type, 1L);
      first.accept(seenByOne);
      one.getTransaction().commit();
      second.accept(seenByTwo);
      two.getTransaction().commit();
    } finally {
      one.close();
      two.close();
    }
    return priceAndDiscount(type);
  }

  private static String priceAndDiscount(Class<?> type) {
    return db.value("select price || '/' || discount from " + type.getSimpleName() + " where id = 1");
  }

  @Test
  void theSecondEditorErasesTheFirst() {
    assertEquals("100/60", twoEditors(Product.class, p -> p.setPrice(50), p -> p.setDiscount(60)));
  }

  @Test
  void dynamicUpdateKeepsBothButNobodyCheckedThemTogether() {
    // each of them saw a valid product, and together the discount is larger than the price
    assertEquals("50/60", twoEditors(DynamicProduct.class, p -> p.setPrice(50), p -> p.setDiscount(60)));
  }

  @Test
  void versionRefusesTheSecondEditor() {
    RollbackException refused =
        assertThrows(
            RollbackException.class,
            () -> twoEditors(VersionedProduct.class, p -> p.setPrice(50), p -> p.setDiscount(60)));
    assertInstanceOf(OptimisticLockException.class, refused.getCause());
    assertEquals("50/40", priceAndDiscount(VersionedProduct.class));
  }

  /** Opening a form and saving it are two requests. Both forms were opened with price 100, discount 40, version 0. */
  @Test
  void versionDoesNotHelpIfTheFormDoesNotCarryIt() {
    db.run(em -> new ProductEdit(em).applyToVersioned(1L, new ProductForm("P1", 50, 40)));
    db.run(em -> new ProductEdit(em).applyToVersioned(1L, new ProductForm("P1", 100, 60)));
    assertEquals("100/60", priceAndDiscount(VersionedProduct.class));
  }

  @Test
  void theFormCarriesTheVersion() {
    db.run(em -> new ProductEdit(em).applyIfUnchanged(1L, 0, new ProductForm("P1", 50, 40)));
    assertThrows(
        OptimisticLockException.class,
        () -> db.run(em -> new ProductEdit(em).applyIfUnchanged(1L, 0, new ProductForm("P1", 100, 60))));
    assertEquals("50/40", priceAndDiscount(VersionedProduct.class));
  }

  // --- the list screen

  private record Read(long bytes, int managed) {}

  private static Read read(Consumer<EntityManager> list) {
    return db.call(
        em -> {
          long before = CountingSocketFactory.BYTES_READ.get();
          list.accept(em);
          return new Read(
              CountingSocketFactory.BYTES_READ.get() - before,
              em.unwrap(Session.class).getStatistics().getEntityCount());
        });
  }

  @Test
  void fiftyProductsOnTheListScreen() {
    Read entities = read(em -> assertEquals(50, new ProductList(em).entities().size()));
    Read rows = read(em -> assertEquals(50, new ProductList(em).rows().size()));
    result("list of entities", entities);
    result("list of records", rows);
    assertEquals(50, entities.managed());
    assertEquals(0, rows.managed());
    assertTrue(entities.bytes() > 250_000);
    assertTrue(rows.bytes() < 3_000);
  }

  // --- raising every price by 10%

  @Test
  void aThousandPricesOneByOne() {
    assertEquals(1001, db.statements(() -> db.run(em -> new PriceRise(em).oneByOne())).size());
    assertEquals(110, price(VersionedProduct.class));
    assertEquals("1", db.value("select version from VersionedProduct where id = 1"));
  }

  @Test
  void aThousandPricesInOneStatement() {
    assertEquals(1, db.statements(() -> db.run(em -> new PriceRise(em).inOneStatement())).size());
    assertEquals(110, price(VersionedProduct.class));
    assertEquals("0", db.value("select version from VersionedProduct where id = 1"));
  }

  /** Hibernate compares with the version it loaded, so setting the form's version on the entity changes nothing. */
  @Test
  void settingTheVersionIsNotComparingIt() {
    db.run(em -> new ProductEdit(em).applyIfUnchanged(1L, 0, new ProductForm("P1", 50, 40)));
    db.run(
        em -> {
          VersionedProduct product = em.find(VersionedProduct.class, 1L);
          setVersion(product, 0);
          product.setPrice(100);
          product.setDiscount(60);
        });
    assertEquals("100/60", priceAndDiscount(VersionedProduct.class));
  }

  private static void setVersion(VersionedProduct product, int version) {
    try {
      Field field = VersionedProduct.class.getDeclaredField("version");
      field.setAccessible(true);
      field.setInt(product, version);
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The method joins the caller's transaction, and its own readOnly is ignored. */
  @Test
  void readOnlyIsIgnoredInsideAnOrdinaryTransaction() {
    new TransactionTemplate(new JpaTransactionManager(db.factory))
        .executeWithoutResult(status -> db.page().showWithVatReadOnly(1L));
    assertEquals(120, price(Product.class));
  }

  /** Somebody has product 1 open in the edit form while all prices go up, and then saves a new name. */
  private void riseWhileTheFormIsOpen(Consumer<EntityManager> rise) {
    EntityManager form = db.factory.createEntityManager();
    try {
      form.getTransaction().begin();
      VersionedProduct open = form.find(VersionedProduct.class, 1L);
      db.run(rise);
      open.setName("new");
      form.getTransaction().commit();
    } finally {
      form.close();
    }
  }

  @Test
  void theOpenFormPutsTheOldPriceBack() {
    riseWhileTheFormIsOpen(em -> new PriceRise(em).inOneStatement());
    assertEquals(100, price(VersionedProduct.class));
  }

  @Test
  void theOpenFormIsRefusedIfTheVersionMoves() {
    assertThrows(
        RollbackException.class, () -> riseWhileTheFormIsOpen(em -> new PriceRise(em).inOneStatementWithVersion()));
    assertEquals(110, price(VersionedProduct.class));
  }

  @Test
  void anObjectLoadedEarlierKeepsTheOldPrice() {
    db.run(
        em -> {
          VersionedProduct product = em.find(VersionedProduct.class, 1L);
          new PriceRise(em).inOneStatement();
          assertEquals(100, product.getPrice());
          assertEquals(100, em.find(VersionedProduct.class, 1L).getPrice());
        });
    assertEquals(110, price(VersionedProduct.class));
  }
}
