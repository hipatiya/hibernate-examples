package com.hipatiya.examples.orders;

import jakarta.persistence.EntityManager;
import java.util.List;

/** The newest orders, with the customer's name and the total of the order lines. */
public class OrderList {

  private final EntityManager em;

  public OrderList(EntityManager em) {
    this.em = em;
  }

  /** Nothing is fetched up front: every customer and every list of lines is a query of its own. */
  public List<Order> plain(int size) {
    return em.createQuery("select o from Order o order by o.id desc", Order.class)
        .setMaxResults(size)
        .getResultList();
  }

  /** One query. Before Hibernate 7.4 it reads every order in the table and cuts the page in memory. */
  public List<Order> joinFetchLines(int size) {
    return em.createQuery(
            "select o from Order o join fetch o.customer left join fetch o.lines order by o.id desc", Order.class)
        .setMaxResults(size)
        .getResultList();
  }

  /** Joins only the customer. The lines come in batches if hibernate.default_batch_fetch_size is set. */
  public List<Order> joinFetchCustomer(int size) {
    return em.createQuery("select o from Order o join fetch o.customer order by o.id desc", Order.class)
        .setMaxResults(size)
        .getResultList();
  }

  /** Two queries: the page is cut on the ids, then the lines are joined for those orders only. */
  public List<Order> idsFirst(int size) {
    List<Long> ids =
        em.createQuery("select o.id from Order o order by o.id desc", Long.class)
            .setMaxResults(size)
            .getResultList();
    if (ids.isEmpty()) {
      return List.of();
    }
    return em.createQuery(
            "select distinct o from Order o join fetch o.customer left join fetch o.lines"
                + " where o.id in :ids order by o.id desc",
            Order.class)
        .setParameter("ids", ids)
        .getResultList();
  }

  /** No entities: the database adds up the lines and sends one row per order. */
  public List<OrderRow> rows(int size) {
    return em.createQuery(
            "select new com.hipatiya.examples.orders.OrderRow(o.id, c.name, coalesce(sum(l.price), 0L))"
                + " from Order o join o.customer c left join o.lines l group by o.id, c.name order by o.id desc",
            OrderRow.class)
        .setMaxResults(size)
        .getResultList();
  }

  /** What the screen does with the entities. */
  public static List<OrderRow> render(List<Order> orders) {
    return orders.stream()
        .map(
            o ->
                new OrderRow(
                    o.getId(),
                    o.getCustomer().getName(),
                    o.getLines().stream().mapToLong(OrderLine::getPrice).sum()))
        .toList();
  }
}
