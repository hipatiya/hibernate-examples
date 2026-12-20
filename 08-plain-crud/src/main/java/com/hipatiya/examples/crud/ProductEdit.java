package com.hipatiya.examples.crud;

import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;

/** Saves the edit form. */
public class ProductEdit {

  private final EntityManager em;

  public ProductEdit(EntityManager em) {
    this.em = em;
  }

  /** Builds an entity from the form and merges it: every field the form does not have becomes null. */
  public void merge(Long id, ProductForm form) {
    em.merge(new Product(id, form.name(), form.price(), form.discount(), null));
  }

  /** Loads the product and changes only what the form has. No save call is needed. */
  public void apply(Long id, ProductForm form) {
    Product product = em.find(Product.class, id);
    product.setName(form.name());
    product.setPrice(form.price());
    product.setDiscount(form.discount());
  }

  /** @Version alone does not help here: the product is loaded again on save, so its version is always the latest. */
  public void applyToVersioned(Long id, ProductForm form) {
    fill(em.find(VersionedProduct.class, id), form);
  }

  /** The form brings back the version it was opened with. */
  public void applyIfUnchanged(Long id, int formVersion, ProductForm form) {
    VersionedProduct product = em.find(VersionedProduct.class, id);
    if (product.getVersion() != formVersion) {
      throw new OptimisticLockException("Changed since the form was opened");
    }
    fill(product, form);
  }

  private static void fill(VersionedProduct product, ProductForm form) {
    product.setName(form.name());
    product.setPrice(form.price());
    product.setDiscount(form.discount());
  }
}
