package com.example.demo.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "audit_log", schema = "app")
public class AuditLog {
  private String actor;
}
