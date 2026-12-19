package com.example.demo.model;

public record ChatSummary(String title, int count) implements Printable {
  public ChatSummary {
    if (title == null) title = "untitled";
  }

  @Override
  public String label() {
    return title + ":" + count;
  }
}
