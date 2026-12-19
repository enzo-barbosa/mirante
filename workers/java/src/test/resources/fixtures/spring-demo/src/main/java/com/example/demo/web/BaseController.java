package com.example.demo.web;

public abstract class BaseController {
  protected String normalize(String value) {
    return value == null ? "" : value.trim();
  }
}
