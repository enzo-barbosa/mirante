package com.example.neg;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = TABLE_NAME)
public class DynamicTableEntity {
  static final String TABLE_NAME = "known_table";
}
