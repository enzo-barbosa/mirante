package com.example.res.model;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class Profile {
  private String displayName;
  private boolean active;
  private String title;

  public String getTitle() {
    return title;
  }
}
