package com.example.demo.domain;

import com.example.demo.model.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "chat_message")
public class ChatMessage extends BaseEntity {
  private Long id;

  public Long getId() {
    return id;
  }
}
