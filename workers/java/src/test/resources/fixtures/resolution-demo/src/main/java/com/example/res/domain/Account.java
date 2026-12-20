package com.example.res.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "account")
public class Account {
  private Long id;
  private String name;
}
