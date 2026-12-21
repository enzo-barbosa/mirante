package com.example.rules.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "invoices")
public class Invoice {
  private Long id;
  private String number;
}
