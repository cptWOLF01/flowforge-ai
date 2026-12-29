package com.flowforge.common;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import java.util.*;

public final class Data {

  public static final ObjectMapper JSON = new ObjectMapper();

  public static java.net.URI staticAddress(String value) {
    check(!value.contains("{") && !value.contains("}"),
      "Use a fixed URL without {{field}} placeholders. Pass changing values in a separate mapping or request body.");
    try {
      return java.net.URI.create(value);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException("Enter a valid, fixed HTTPS URL without spaces or placeholders.");
    }
  }

  public static UUID owner() {
    return UUID.fromString(
      org.springframework.security.core.context.SecurityContextHolder.getContext()
        .getAuthentication()
        .getName()
    );
  }

  public static JsonNode json(String raw) {
    try {
      return JSON.readTree(raw);
    } catch (Exception e) {
      throw new IllegalArgumentException("Invalid JSON");
    }
  }

  public static void check(boolean ok, String message) {
    if (!ok) throw new IllegalArgumentException(message);
  }

  public static String required(JsonNode n, String key) {
    String v = n.path(key).asText("");
    check(!v.isBlank(), "Missing " + key);
    return v;
  }
}
