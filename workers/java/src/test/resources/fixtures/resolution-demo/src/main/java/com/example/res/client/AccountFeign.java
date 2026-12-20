package com.example.res.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

@FeignClient(name = "accounts", url = "${accounts.base-url}")
public interface AccountFeign {
  @GetMapping("/v1/accounts/{id}")
  String getAccount(Long id);
}
