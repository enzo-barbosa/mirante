package com.example.demo.events;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
public class ChatListener {
  @EventListener
  public void onEvent(Object event) {}
}
