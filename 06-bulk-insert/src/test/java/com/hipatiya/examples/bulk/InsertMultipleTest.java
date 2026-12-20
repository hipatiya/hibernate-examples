package com.hipatiya.examples.bulk;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Hibernate 7 only: the older versions do not have insertMultiple(). */
class InsertMultipleTest {

  @Test
  void insertMultiple() throws Exception {
    try (Database db = new Database()) {
      EntityManagerFactory factory = db.factory(Map.of());
      List<Product> products =
          BulkInsertTest.FEED.stream().map(row -> new Product(row.name(), row.price())).toList();
      // no setting needed, but a new block of ids still sends what is waiting: 200 + 200
      int trips = Database.statelessRoundTrips("insertMultiple", factory, s -> s.insertMultiple(products));
      factory.close();
      assertEquals(400, trips);
    }
  }
}
