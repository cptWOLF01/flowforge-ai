package com.flowforge.nodes;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
public class Catalog {

  public record Definition(
    String group,
    JsonNode defaults,
    List<String> required,
    boolean external,
    boolean unsafe
  ) {}

  public static final Map<String, Definition> types = new LinkedHashMap<>();

  static void add(
    String group,
    String names,
    String defaults,
    String required,
    boolean external,
    boolean unsafe
  ) {
    for (String name : names.split(" "))
      types.put(
        name,
        new Definition(
          group,
          json(defaults),
          required.isEmpty() ? List.of() : List.of(required.split(" ")),
          external,
          unsafe
        )
      );
  }

  static void local(
    String group,
    String names,
    String defaults,
    String required
  ) {
    add(group, names, defaults, required, false, false);
  }

  static {
    local("Triggers", "MANUAL_TRIGGER WEBHOOK_TRIGGER", "{}", "");
    local(
      "Triggers",
      "SCHEDULED_TRIGGER",
      "{\"cron\":\"0 0 9 * * ?\",\"zone\":\"UTC\",\"misfire\":\"SKIP\"}",
      "cron zone"
    );
    add(
      "Integrations",
      "HTTP_REQUEST",
      "{\"method\":\"GET\",\"url\":\"\"}",
      "url method",
      true,
      false
    );
    add(
      "Integrations",
      "SMTP_EMAIL",
      "{\"to\":\"\",\"subject\":\"Welcome\",\"text\":\"\"}",
      "to subject text",
      true,
      true
    );
    add(
      "Integrations",
      "DISCORD_WEBHOOK SLACK_WEBHOOK",
      "{\"text\":\"\"}",
      "text",
      true,
      true
    );
    add(
      "Integrations",
      "GITHUB_REPO GITHUB_ISSUES",
      "{\"repo\":\"\"}",
      "repo",
      true,
      false
    );
    add(
      "Integrations",
      "GITHUB_CREATE",
      "{\"repo\":\"\",\"title\":\"\",\"body\":\"\"}",
      "repo title",
      true,
      true
    );
    add(
      "Integrations",
      "POSTGRES_SELECT",
      "{\"column\":\"email\",\"value\":\"\"}",
      "column value",
      true,
      false
    );
    add(
      "Integrations",
      "POSTGRES_INSERT",
      "{\"email\":\"\"}",
      "email",
      true,
      true
    );
    add(
      "Integrations",
      "POSTGRES_UPDATE",
      "{\"id\":1,\"email\":\"\"}",
      "id email",
      true,
      true
    );
    local(
      "Logic",
      "IF FILTER VALIDATION",
      "{\"left\":\"{{trigger.value}}\",\"operator\":\"eq\",\"right\":true}",
      "operator"
    );
    local(
      "Logic",
      "SWITCH",
      "{\"value\":\"{{trigger.value}}\",\"cases\":[\"A\",\"B\"]}",
      "value cases"
    );
    local("Logic", "MERGE", "{\"join\":\"ALL_ACTIVE\"}", "join");
    local("Logic", "SPLIT", "{}", "");
    local(
      "Data",
      "SET_VARIABLE",
      "{\"name\":\"customerName\",\"value\":\"\"}",
      "name"
    );
    local("Data", "JSON_PARSER", "{\"text\":\"{{trigger.text}}\"}", "text");
    local(
      "Data",
      "JSON_MAPPER",
      "{\"fields\":{\"result\":\"{{input}}\"}}",
      "fields"
    );
    local("Data", "TEXT_FORMATTER", "{\"text\":\"{{input}}\"}", "text");
    local(
      "Data",
      "DATE_FORMATTER",
      "{\"date\":\"{{trigger.date}}\",\"pattern\":\"yyyy-MM-dd\"}",
      "date pattern"
    );
    local(
      "Data",
      "ARRAY_FILTER",
      "{\"items\":\"{{input.items}}\",\"key\":\"location\",\"operator\":\"eq\",\"right\":\"Pune\"}",
      "items key operator"
    );
    local(
      "Data",
      "REMOVE_DUPLICATES",
      "{\"items\":\"{{input.items}}\"}",
      "items"
    );
    local(
      "Data",
      "TEXT_SPLIT",
      "{\"text\":\"{{trigger.text}}\",\"separator\":\",\"}",
      "text"
    );
    local(
      "Data",
      "TEXT_JOIN",
      "{\"items\":\"{{trigger.items}}\",\"separator\":\", \"}",
      "items"
    );
    local(
      "Data",
      "TEXT_REPLACE",
      "{\"text\":\"{{trigger.text}}\",\"find\":\"red\",\"replacement\":\"orange\"}",
      "text find"
    );
    local(
      "Data",
      "LIST_ITEM",
      "{\"items\":\"{{trigger.items}}\",\"index\":\"{{trigger.index}}\"}",
      "items index"
    );
    local("Data", "COUNT_ITEMS", "{\"items\":\"{{trigger.items}}\"}", "items");
    local(
      "Data",
      "ROUND_NUMBER",
      "{\"number\":\"{{trigger.number}}\",\"places\":2}",
      "number places"
    );
    local("Data", "BASE64_ENCODE", "{\"text\":\"{{trigger.text}}\"}", "text");
    local("Utility", "DELAY", "{\"seconds\":5}", "seconds");
    local("Utility", "LOG STOP ERROR_HANDLER", "{}", "");
    add(
      "AI",
      "TEXT_GENERATION SUMMARISATION CLASSIFICATION",
      "{\"prompt\":\"{{input}}\",\"model\":\"gpt-4o-mini\"}",
      "prompt model",
      true,
      true
    );
  }

  public static boolean unsafe(String type, JsonNode c) {
    return (
      types.get(type).unsafe ||
      (type.equals("HTTP_REQUEST") && !c.path("method").asText().equals("GET"))
    );
  }

  @GetMapping("/api/v1/nodes")
  Map<String, Definition> list() {
    return types;
  }
}
