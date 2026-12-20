package com.hipatiya.examples.orders;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.util.HashSet;
import java.util.Set;
import org.hibernate.annotations.BatchSize;

/** The same table, with sets instead of lists. Only the lines are loaded in batches. */
@Entity
@Table(name = "orders")
public class OrderWithSets {

  @Id
  private Long id;

  @OneToMany
  @JoinColumn(name = "order_id")
  @BatchSize(size = 20)
  private Set<OrderLine> lines = new HashSet<>();

  @OneToMany
  @JoinColumn(name = "order_id")
  private Set<Shipment> shipments = new HashSet<>();

  protected OrderWithSets() {}

  public Set<OrderLine> getLines() {
    return lines;
  }

  public Set<Shipment> getShipments() {
    return shipments;
  }
}
