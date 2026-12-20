package com.hipatiya.examples.bulk;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "orders")
public class Order {

  @Id
  private Long id;

  @OneToMany(mappedBy = "order", cascade = CascadeType.PERSIST)
  private List<OrderLine> lines = new ArrayList<>();

  protected Order() {}

  public Order(Long id, int lineCount) {
    this.id = id;
    for (int i = 0; i < lineCount; i++) {
      lines.add(new OrderLine(id * 10 + i, this));
    }
  }
}
