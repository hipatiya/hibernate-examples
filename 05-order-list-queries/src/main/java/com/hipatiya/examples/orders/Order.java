package com.hipatiya.examples.orders;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "orders")
public class Order {

  @Id
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "customer_id")
  private Customer customer;

  @OneToMany(mappedBy = "order", cascade = CascadeType.PERSIST)
  private List<OrderLine> lines = new ArrayList<>();

  @OneToMany(mappedBy = "order", cascade = CascadeType.PERSIST)
  private List<Shipment> shipments = new ArrayList<>();

  protected Order() {}

  public Order(Long id, Customer customer) {
    this.id = id;
    this.customer = customer;
  }

  public void addLine(OrderLine line) {
    lines.add(line);
  }

  public void addShipment(Shipment shipment) {
    shipments.add(shipment);
  }

  public Long getId() {
    return id;
  }

  public Customer getCustomer() {
    return customer;
  }

  public List<OrderLine> getLines() {
    return lines;
  }

  public List<Shipment> getShipments() {
    return shipments;
  }
}
