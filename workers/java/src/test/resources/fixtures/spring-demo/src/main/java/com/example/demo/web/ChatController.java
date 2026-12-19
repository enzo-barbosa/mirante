package com.example.demo.web;

import com.example.demo.model.ChatSummary;
import com.example.demo.model.Printable;
import com.example.demo.service.AuditService;
import com.example.demo.service.ChatService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/chats")
public class ChatController extends BaseController implements Printable {
  private final ChatService chatService;
  private final AuditService auditService;

  @Autowired
  private JdbcClient jdbcClient;

  public ChatController(ChatService chatService, @Value("${app.greeting}") String greeting) {
    this.chatService = chatService;
  }

  @GetMapping("/{id}")
  public ChatSummary get(Long id) {
    return new ChatSummary("x", 1);
  }

  public ChatSummary get(String name) {
    return new ChatSummary(name, 2);
  }

  @PostMapping(value = {"/messages", "/messages/batch"})
  public ChatSummary post(String text) {
    return new ChatSummary(text, 1);
  }

  @RequestMapping(path = "/status", method = {RequestMethod.GET, RequestMethod.POST})
  public String status() {
    return "ok";
  }

  @RequestMapping("/any")
  public String anyMethod() {
    return "any";
  }

  private void helper() {}

  @Override
  public String label() {
    return "controller";
  }
}
