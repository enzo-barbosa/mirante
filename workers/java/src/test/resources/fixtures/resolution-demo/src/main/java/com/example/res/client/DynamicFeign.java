package com.example.res.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

@FeignClient(name = "dynamic", url = "${unknown.base-url}")
public interface DynamicFeign {
  @GetMapping("/v1/dynamic")
  String getDynamic();
}
