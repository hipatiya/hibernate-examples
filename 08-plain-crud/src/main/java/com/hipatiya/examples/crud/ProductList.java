package com.hipatiya.examples.crud;

import jakarta.persistence.EntityManager;
import java.util.List;

/** The list screen: id, name and price of 50 products. */
public class ProductList {

  private final EntityManager em;

  public ProductList(EntityManager em) {
    this.em = em;
  }

  public List<Product> entities() {
    return em.createQuery("select p from Product p order by p.id", Product.class).setMaxResults(50).getResultList();
  }

  public List<ProductRow> rows() {
    return em.createQuery(
            "select new com.hipatiya.examples.crud.ProductRow(p.id, p.name, p.price)"
                + " from Product p order by p.id",
            ProductRow.class)
        .setMaxResults(50)
        .getResultList();
  }
}
