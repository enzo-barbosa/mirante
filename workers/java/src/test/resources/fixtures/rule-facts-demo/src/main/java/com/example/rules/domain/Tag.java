package com.example.rules.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "tags")
public class Tag {
  private Long id;
  private String label;
}
