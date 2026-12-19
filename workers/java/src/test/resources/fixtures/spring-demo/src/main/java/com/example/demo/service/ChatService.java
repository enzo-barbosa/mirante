package com.example.demo.service;

import com.example.demo.repository.ChatRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChatService {
  private final ChatRepository repository;
  private final JdbcClient jdbcClient;
  private final AuditService auditService;

  @Autowired
  private AuditService auditField;

  public ChatService(ChatRepository repository, JdbcClient jdbcClient) {
    this.repository = repository;
    this.jdbcClient = jdbcClient;
  }

  @Transactional
  public void send(Long chatId, String text) {
    auditService.record(text);
  }
}
