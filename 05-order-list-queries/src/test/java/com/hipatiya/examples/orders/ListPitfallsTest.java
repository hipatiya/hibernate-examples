package com.hipatiya.examples.orders;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/** Two ways in which a join fetch changes the list itself. */
class ListPitfallsTest {

  @Test
  void joinsThatRepeatOrLoseOrders() throws Exception {
    try (Database db = new Database()) {
      EntityManagerFactory factory = db.factory(Map.of("hibernate.hbm2ddl.auto", "create"));
      Database.run(
          factory,
          em -> {
            for (long id = 1; id <= 20; id++) {
              Customer customer = new Customer(id, "C" + id);
              em.persist(customer);
              Order order = new Order(id, customer);
              for (int i = 0; i < 5; i++) {
                order.addLine(new OrderLine(id * 10 + i, order, "P", 100));
              }
              em.persist(order);
            }
          });

      // Hibernate 5.6 repeats each order once per line, unless the query says distinct
      boolean hibernate5 = org.hibernate.Version.getVersionString().startsWith("5.");
      assertEquals(hibernate5 ? 100 : 20, ordersWithLines(factory, "").size());
      assertEquals(20, ordersWithLines(factory, "distinct ").size());

      Database.run(factory, em -> em.persist(new Order(21L, null)));
      assertEquals(20, newest(factory, "join fetch o.customer"), "order 21 has no customer");
      assertEquals(21, newest(factory, "left join fetch o.customer"));
      factory.close();
    }
  }

  private static List<Order> ordersWithLines(EntityManagerFactory factory, String distinct) {
    return Database.call(
        factory,
        em ->
            em.createQuery(
                    "select "
                        + distinct
                        + "o from Order o join fetch o.customer left join fetch o.lines where o.id in :ids",
                    Order.class)
                .setParameter("ids", LongStream.rangeClosed(1, 20).boxed().toList())
                .getResultList());
  }

  private static long newest(EntityManagerFactory factory, String join) {
    return Database.call(
        factory,
        em ->
            em.createQuery("select o from Order o " + join + " order by o.id desc", Order.class)
                .setMaxResults(20)
                .getResultList()
                .get(0)
                .getId());
  }
}
