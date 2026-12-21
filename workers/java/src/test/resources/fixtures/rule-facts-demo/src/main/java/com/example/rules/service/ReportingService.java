package com.example.rules.service;

import com.example.rules.domain.Order;
import com.example.rules.repository.OrderRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class ReportingService {
  private final OrderRepository orderRepository;

  public ReportingService(OrderRepository orderRepository) {
    this.orderRepository = orderRepository;
  }

  public List<Order> list() {
    return orderRepository.findAll();
  }

  @Transactional(readOnly = false)
  public void write() {
    orderRepository.findByStatus("WRITE");
  }
}
