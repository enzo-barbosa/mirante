package com.example.rules.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.util.List;

@Entity
@Table(name = "orders")
public class Order {
  @Id
  private Long id;

  @OneToMany(mappedBy = "order")
  private List<OrderItem> items;

  @ManyToMany
  private List<Tag> tags;

  @ManyToOne
  private Customer customer;

  @OneToOne(fetch = FetchType.LAZY)
  private Invoice invoice;

  public Order(Long id) {
    this.id = id;
  }

  public Long getId() {
    return id;
  }

  public List<OrderItem> getItems() {
    return items;
  }

  public Customer getCustomer() {
    return customer;
  }
}
