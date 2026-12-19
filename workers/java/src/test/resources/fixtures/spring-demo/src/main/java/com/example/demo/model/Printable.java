package com.example.demo.model;

public interface Printable {
  String label();

  default String upperLabel() {
    return label().toUpperCase();
  }

  private void helper() {}
}
