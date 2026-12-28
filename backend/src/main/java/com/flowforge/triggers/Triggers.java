package com.flowforge.triggers;

import static com.flowforge.common.Data.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.fasterxml.jackson.databind.node.*;
import com.flowforge.credentials.Vault;
import com.flowforge.execution.Runs;
import java.time.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class Triggers {

  final JdbcTemplate db;
  final Vault vault;
  final Runs runs;

  Triggers(JdbcTemplate db, Vault vault, Runs runs) {
    this.db = db;
    this.vault = vault;
    this.runs = runs;
  }

  @GetMapping("/webhooks")
  Object hooks() {
    return db.queryForList(
      "select h.id,w.id workflow,w.draft->>'name' name from webhook_endpoints h join workflows w on w.id=h.workflow where w.owner=? and w.status='ACTIVE' and h.credential is not null",
      owner()
    );
  }

  @GetMapping("/schedules")
  Object schedules() throws Exception {
    var rows = db.queryForList(
      "select s.*,w.draft->>'name' name from workflow_schedules s join workflows w on w.id=s.workflow where w.owner=?",
      owner()
    );
    for (var row : rows) {
      var cron = new org.quartz.CronExpression((String) row.get("cron"));
      cron.setTimeZone(TimeZone.getTimeZone((String) row.get("zone")));
      row.put("next", cron.getNextValidTimeAfter(new Date()));
    }
    return rows;
  }

  @PostMapping("/hooks/{id}")
  @Transactional
  @ResponseStatus(HttpStatus.ACCEPTED)
  Object accept(
    @PathVariable UUID id,
    @RequestHeader("X-Delivery") String delivery,
    @RequestHeader("X-Timestamp") long timestamp,
    @RequestHeader("X-Signature") String signature,
    @RequestBody byte[] body
  ) throws Exception {
    check(
      delivery.matches("[a-zA-Z0-9_-]{1,120}") && body.length <= 262144,
      "Invalid delivery"
    );
    long now = Instant.now().getEpochSecond();
    check(timestamp >= now - 300 && timestamp <= now + 300, "Expired");
    var row = db.queryForMap(
      "select w.id,w.owner,w.published,h.credential from webhook_endpoints h join workflows w on w.id=h.workflow where h.id=? and w.status='ACTIVE' and h.credential is not null for share of w",
      id
    );
    UUID user = (UUID) row.get("owner"),
      workflow = (UUID) row.get("id");
    var mac = Mac.getInstance("HmacSHA256");
    mac.init(
      new SecretKeySpec(
        vault
          .secret(user, (UUID) row.get("credential"), "webhook-trigger")
          .getBytes(UTF_8),
        "HmacSHA256"
      )
    );
    mac.update((timestamp + "." + delivery + ".").getBytes(UTF_8));
    if (
      !java.security.MessageDigest.isEqual(
        mac.doFinal(body),
        HexFormat.of().parseHex(signature)
      )
    ) throw new org.springframework.web.server.ResponseStatusException(
      HttpStatus.UNAUTHORIZED
    );
    com.flowforge.workflow.Workflows.safe(json(new String(body, UTF_8)));
    db.update(
      "insert into webhook_deliveries(endpoint,delivery) values(?,?) on conflict do nothing",
      id,
      delivery
    );
    return Map.of(
      "id",
      runs.start(
        user,
        workflow,
        (int) row.get("published"),
        JSON.createObjectNode().set("trigger", json(new String(body, UTF_8))),
        false,
        "hook:" + id + ":" + delivery
      )
    );
  }
}
