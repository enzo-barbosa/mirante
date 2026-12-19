package com.example.demo.model;

public enum Status {
  ACTIVE,
  ARCHIVED;

  public boolean isActive() {
    return this == ACTIVE;
  }
}
