package com.example.demo.service;

import java.time.Clock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class AuditService {
  private final Clock clock;

  @Autowired
  public AuditService(Clock clock) {
    this.clock = clock;
  }

  public AuditService(String mode) {
    this.clock = null;
  }

  public void record(String event) {}
}
