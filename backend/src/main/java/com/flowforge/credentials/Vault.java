package com.flowforge.credentials;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import com.flowforge.graph.Plan;
import com.flowforge.nodes.Catalog;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/credentials")
public class Vault {

  final JdbcTemplate db;
  final Map<String, String> keys = new HashMap<>();
  final String current;
  public final boolean demo;
  final Set<String> hosts;

  public Vault(
    JdbcTemplate db,
    @Value("${MASTER_KEY}") String master,
    @Value("${KEY_ID:v1}") String keyId,
    @Value("${OLD_KEYS:}") String old,
    @Value("${ALLOWED_HOSTS:}") String allow,
    org.springframework.core.env.Environment env
  ) {
    this.db = db;
    current = keyId;
    demo = env.matchesProfiles("demo");
    hosts = new HashSet<>(Arrays.asList(allow.split(",")));
    for (String pair : old.split(","))
      if (pair.contains(":")) keys.put(pair.split(":")[0], pair.split(":")[1]);
    keys.put(current, master.trim());
    check(
      Base64.getDecoder().decode(master.trim()).length == 32,
      "Invalid master key"
    );
  }

  byte[] crypt(int mode, String kid, byte[] data, String aad) {
    try {
      var cipher = Cipher.getInstance("AES/GCM/NoPadding");
      byte[] nonce = new byte[12];
      if (mode == 1) new SecureRandom().nextBytes(nonce);
      else System.arraycopy(data, 0, nonce, 0, 12);
      cipher.init(
        mode,
        new SecretKeySpec(Base64.getDecoder().decode(keys.get(kid)), "AES"),
        new GCMParameterSpec(128, nonce)
      );
      cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
      if (mode == 2) return cipher.doFinal(data, 12, data.length - 12);
      return java.nio.ByteBuffer.allocate(28 + data.length)
        .put(nonce)
        .put(cipher.doFinal(data))
        .array();
    } catch (Exception e) {
      throw new IllegalArgumentException("Credential unavailable");
    }
  }

  public String secret(UUID user, UUID id, String dest) {
    return db.queryForObject(
      "select encrypted,key_id from credentials where owner=? and id=? and destination=?",
      (r, i) ->
        new String(
          crypt(2, r.getString(2), r.getBytes(1), user + ":" + id + ":" + dest),
          StandardCharsets.UTF_8
        ),
      user,
      id,
      dest
    );
  }

  @GetMapping
  Object list() {
    return db.queryForList(
      "select id,name,destination,key_id from credentials where owner=?",
      owner()
    );
  }

  @PostMapping
  Object create(@RequestBody JsonNode c) {
    UUID id = UUID.randomUUID();
    String d = required(c, "destination");
    check(d.matches("[a-zA-Z0-9.-]+"), "Use a hostname or connector name");
    db.update(
      "insert into credentials values(?,?,?,?,?,?)",
      id,
      owner(),
      required(c, "name"),
      d,
      current,
      encrypt(id, d, c)
    );
    return Map.of("id", id);
  }

  byte[] encrypt(UUID id, String d, JsonNode c) {
    return crypt(
      1,
      current,
      required(c, "secret").getBytes(StandardCharsets.UTF_8),
      owner() + ":" + id + ":" + d
    );
  }

  @PatchMapping("/{id}")
  void rotate(@PathVariable UUID id, @RequestBody JsonNode c) {
    String d = destination(id);
    db.update(
      "update credentials set encrypted=?,key_id=? where id=? and owner=?",
      encrypt(id, d, c),
      current,
      id,
      owner()
    );
  }

  String destination(UUID id) {
    return db.queryForObject(
      "select destination from credentials where id=? and owner=?",
      String.class,
      id,
      owner()
    );
  }

  @DeleteMapping("/{id}")
  void delete(@PathVariable UUID id) {
    db.update("delete from credentials where owner=? and id=?", owner(), id);
  }

  @PostMapping("/{id}/test")
  Object test(@PathVariable UUID id) {
    return Map.of(
      "decryptable",
      !secret(owner(), id, destination(id)).isBlank()
    );
  }

  public String destination(String t, JsonNode c) {
    if (t.startsWith("GITHUB")) return "api.github.com";
    if (t.equals("HTTP_REQUEST")) {
      java.net.URI u = java.net.URI.create(required(c, "url"));
      if (
        demo && u.toString().matches("http://mock:8080/(jobs|fail|notify|slow)")
      ) return "mock";
      check(
        "https".equals(u.getScheme()) &&
          u.getHost() != null &&
          hosts.contains(u.getHost()) &&
          u.getRawUserInfo() == null &&
          u.getPort() == -1 &&
          u.getFragment() == null,
        "Use an approved HTTPS host"
      );
      return u.getHost();
    }
    if (Catalog.types.get(t).group().equals("AI")) return "api.openai.com";
    return t.toLowerCase(Locale.ROOT).replace('_', '-');
  }

  public Plan validate(UUID user, JsonNode graph, boolean simulation) {
    Plan plan = new Plan(graph);
    for (var n : plan.nodes.values()) {
      String t = Plan.type(n);
      var c = n.get("config");
      if (
        !Catalog.types.get(t).external() && !t.equals("WEBHOOK_TRIGGER")
      ) continue;
      String dest = destination(t, c);
      if (simulation) continue;
      if (c.hasNonNull("credentialId")) secret(
        user,
        UUID.fromString(required(c, "credentialId")),
        dest
      );
      else check(
        t.equals("HTTP_REQUEST") ||
          t.equals("GITHUB_REPO") ||
          t.equals("GITHUB_ISSUES") ||
          (demo &&
            (t.startsWith("POSTGRES") ||
              t.equals("SMTP_EMAIL") ||
              t.equals("DISCORD_WEBHOOK"))),
        "Credential required for " + dest
      );
    }
    return plan;
  }
}
