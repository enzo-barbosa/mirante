package com.example.res.service;

import java.util.concurrent.CompletableFuture;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
public class AsyncNotifier {
  @Async
  public CompletableFuture<String> notifyUser(String name) {
    return null;
  }

  public void syncWork() {}

  public CompletableFuture<String> futureResult() {
    return null;
  }
}
