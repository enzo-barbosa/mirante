package com.example.demo.jobs;

import org.springframework.scheduling.annotation.Scheduled;

public class RetentionJob {
  @Scheduled(fixedDelay = 1000)
  void purge() {}
}
