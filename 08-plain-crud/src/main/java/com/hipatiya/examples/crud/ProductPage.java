package com.hipatiya.examples.crud;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.transaction.annotation.Transactional;

/** The product page, which shows the price with 20% VAT. */
public class ProductPage {

  @PersistenceContext
  private EntityManager em;

  /** Nobody calls save here, and the price in the table still goes up every time the page is opened. */
  @Transactional
  public Product showWithVat(Long id) {
    Product product = em.find(Product.class, id);
    product.setPrice(product.getPrice() * 120 / 100); // only for the screen
    return product;
  }

  /** The same code in a read-only transaction. */
  @Transactional(readOnly = true)
  public Product showWithVatReadOnly(Long id) {
    Product product = em.find(Product.class, id);
    product.setPrice(product.getPrice() * 120 / 100);
    return product;
  }

  /** Leaves the entity alone and puts the price for the screen in a record. */
  @Transactional(readOnly = true)
  public ProductRow show(Long id) {
    Product product = em.find(Product.class, id);
    return new ProductRow(id, product.getName(), product.getPrice() * 120 / 100);
  }

  @Transactional(readOnly = true)
  public int updateInReadOnly(Long id) {
    return em.createQuery("update Product p set p.price = 1 where p.id = :id").setParameter("id", id).executeUpdate();
  }
}
