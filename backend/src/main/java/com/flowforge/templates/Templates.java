package com.flowforge.templates;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.flowforge.graph.Plan;
import com.flowforge.workflow.Workflows;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/templates")
public class Templates {

  final JdbcTemplate db;
  public final ArrayNode examples;

  public Templates(JdbcTemplate db) throws Exception {
    this.db = db;
    examples = (ArrayNode) JSON.readTree(
      getClass().getResourceAsStream("/examples.json")
    );
    examples.forEach(Plan::new);
  }

  @GetMapping
  Object list() {
    var list = examples.deepCopy();
    for (String raw : db.queryForList(
      "select definition::text from workflow_templates where owner=?",
      String.class,
      owner()
    ))
      list.add(json(raw));
    return list;
  }

  @PostMapping
  void save(@RequestBody JsonNode definition) {
    Workflows.safe(definition);
    new Plan(definition);
    db.update(
      "insert into workflow_templates(owner,definition) values(?,?::jsonb)",
      owner(),
      definition.toString()
    );
  }
}
