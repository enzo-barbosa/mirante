package com.example.neg;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class DynamicController {
  static final String DYN = "/dyn";
  static final String OTHER = "/other";

  @GetMapping(DYN)
  public String dynamic() {
    return "dyn";
  }

  @GetMapping({"/mixed", OTHER})
  public String mixed() {
    return "mixed";
  }

  @GetMapping("/ok")
  public String ok() {
    return "ok";
  }

  @RequestMapping(path = "/bad-method", method = HttpMethod.GET)
  public String badMethod() {
    return "bad";
  }

  @RequestMapping(path = "/good-method", method = RequestMethod.GET)
  public String goodMethod() {
    return "good";
  }
}
