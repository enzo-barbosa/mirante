package com.example.mono.web;

import com.example.mono.core.CoreService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/mono")
public class WebController {
  private final CoreService coreService;

  public WebController(CoreService coreService) {
    this.coreService = coreService;
  }

  @GetMapping
  public String get() {
    return coreService.value();
  }
}
