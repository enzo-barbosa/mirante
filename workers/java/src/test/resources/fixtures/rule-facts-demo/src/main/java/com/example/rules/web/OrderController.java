package com.example.rules.web;

import com.example.rules.domain.Order;
import com.example.rules.service.OrderService;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
  private final OrderService orderService;

  public OrderController(OrderService orderService) {
    this.orderService = orderService;
  }

  @GetMapping
  public List<Order> all() {
    return orderService.all();
  }

  @GetMapping("/page")
  public Page<Order> page(Pageable pageable) {
    return orderService.page(pageable);
  }

  @GetMapping("/{id}")
  public Order one(@PathVariable Long id) {
    return orderService.one(id);
  }
}
