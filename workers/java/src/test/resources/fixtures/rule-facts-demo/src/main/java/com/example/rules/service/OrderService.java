package com.example.rules.service;

import com.example.rules.domain.Order;
import com.example.rules.domain.OrderItem;
import com.example.rules.repository.OrderRepository;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

@Service
public class OrderService {
  private final OrderRepository orderRepository;
  private final RestTemplate restTemplate;

  public OrderService(OrderRepository orderRepository, RestTemplate restTemplate) {
    this.orderRepository = orderRepository;
    this.restTemplate = restTemplate;
  }

  public List<Order> all() {
    return orderRepository.findAll();
  }

  public Page<Order> page(Pageable pageable) {
    return orderRepository.findPage(pageable);
  }

  public Order one(Long id) {
    return orderRepository.findById(id).orElse(null);
  }

  public int headerQuery() {
    int total = 0;
    for (Order order : orderRepository.findAll()) {
      total += order.getId() == null ? 0 : 1;
    }
    return total;
  }

  public int queryInLoop(List<Long> ids) {
    int count = 0;
    for (Long id : ids) {
      if (orderRepository.findById(id).isPresent()) {
        count++;
      }
    }
    return count;
  }

  public int streamQuery(List<Long> ids) {
    return ids.stream()
        .mapToInt(id -> orderRepository.findById(id).isPresent() ? 1 : 0)
        .sum();
  }

  public List<OrderItem> accessOutside(Order order) {
    return order.getItems();
  }

  public int lazyAccess(List<Order> orders) {
    int total = 0;
    for (Order order : orders) {
      total += order.getItems().size();
    }
    return total;
  }

  public int fieldAccess(List<Order> orders) {
    int total = 0;
    for (Order order : orders) {
      if (order.customer != null) {
        total++;
      }
    }
    return total;
  }

  public int lambdaAccess(List<Order> orders) {
    List<Integer> total = new ArrayList<>();
    orders.forEach((Order order) -> order.getItems().forEach(item -> total.add(1)));
    return total.size();
  }

  public int lambdaAccessUntyped(List<Order> orders) {
    List<Integer> total = new ArrayList<>();
    orders.stream().forEach(order -> total.add(order.getItems().size()));
    return total.size();
  }

  public void drain(List<OrderItem> items) {
    Iterator<OrderItem> iterator = items.iterator();
    while (iterator.hasNext()) {
      orderRepository.findByStatus("PENDING");
    }
  }

  public int indexed(List<Order> orders) {
    int sum = 0;
    for (int i = 0; i < orders.size(); i++) {
      sum++;
    }
    return sum;
  }

  public void doWhile() {
    int i = 0;
    do {
      i++;
    } while (i < 3);
  }

  public String sequential() {
    orderRepository.findByStatus("NEW");
    orderRepository.findByStatus("OLD");
    return "segredo-literal";
  }

  public List<Order> assigned() {
    List<Order> orders = orderRepository.findByStatus("ASSIGNED");
    return orders;
  }

  public Order nestedReturn(Long id) {
    return orderRepository.findById(id).orElseThrow();
  }

  public void callsHelper() {
    helper("nao-armazenar-segredo");
  }

  private void helper(String value) {}

  @Transactional(readOnly = true)
  public List<Order> readOnlyList() {
    return orderRepository.findAll();
  }

  @Transactional
  public String syncOrder(Long id) {
    return restTemplate.getForObject("https://api.example.com/sync", String.class);
  }

  @Async
  public CompletableFuture<String> asyncJob() {
    return CompletableFuture.completedFuture("done-literal");
  }
}
