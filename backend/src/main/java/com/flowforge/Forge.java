package com.flowforge;

import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.*;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class Forge {

  public static void main(String[] args) {
    SpringApplication.run(Forge.class, args);
  }
}
