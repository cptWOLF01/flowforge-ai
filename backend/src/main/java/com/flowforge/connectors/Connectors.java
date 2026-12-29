package com.flowforge.connectors;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.flowforge.credentials.Vault;
import com.flowforge.nodes.Registry.Context;
import io.github.resilience4j.circuitbreaker.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import org.apache.hc.client5.http.*;
import org.apache.hc.client5.http.impl.classic.*;
import org.apache.hc.client5.http.impl.io.*;
import org.springframework.http.*;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.*;
import org.springframework.web.client.RestClient;

@Component
public class Connectors {

  final Vault vault;
  final org.springframework.core.env.Environment env;
  final CircuitBreakerRegistry breakers = CircuitBreakerRegistry.ofDefaults();

  private final java.util.concurrent.ConcurrentMap<
    String,
    java.util.concurrent.Semaphore
  > capacity = new java.util.concurrent.ConcurrentHashMap<>();

  public Connectors(
    Vault v,
    org.springframework.core.env.Environment env,
    io.micrometer.core.instrument.MeterRegistry metrics
  ) {
    breakers
      .getEventPublisher()
      .onEntryAdded(e ->
        metrics.gauge(
          "forge.circuit.open",
          List.of(
            io.micrometer.core.instrument.Tag.of(
              "destination",
              e.getAddedEntry().getName()
            )
          ),
          e.getAddedEntry(),
          b -> b.getState() == CircuitBreaker.State.OPEN ? 1 : 0
        )
      );
    vault = v;
    this.env = env;
  }

  public static class RemoteError extends RuntimeException {

    public final int code, delay;

    public RemoteError(int code, int delay) {
      this.code = code;
      this.delay = delay;
    }
  }

  public JsonNode invoke(Context ctx) throws Exception {
    String t = ctx.type();
    var c = ctx.config();
    String dest = vault.destination(t, c);
    String token = c.hasNonNull("credentialId")
      ? vault.secret(
          ctx.owner(),
          UUID.fromString(required(c, "credentialId")),
          dest
        )
      : "";
    var permits = capacity.computeIfAbsent(dest, k ->
      new java.util.concurrent.Semaphore(6, true)
    );
    permits.acquire();
    try {
      return breakers.circuitBreaker(dest).executeCallable(() -> {
        if (t.startsWith("POSTGRES")) return database(t, c, token);
        if (t.equals("SMTP_EMAIL")) return email(c, token);
        String method = "GET",
          url;
        JsonNode body = null;
        if (t.equals("HTTP_REQUEST")) {
          method = required(c, "method");
          url = required(c, "url");
          body = c.get("body");
        } else if (t.startsWith("GITHUB")) {
          String repo = required(c, "repo");
          check(
            repo.matches("[\\w.-]+/[\\w.-]+") && !repo.contains(".."),
            "Invalid repository"
          );
          url =
            "https://api.github.com/repos/" +
            repo +
            (t.equals("GITHUB_REPO") ? "" : "/issues");
          if (t.equals("GITHUB_CREATE")) {
            method = "POST";
            body = JSON.createObjectNode()
              .put("title", required(c, "title"))
              .put("body", c.path("body").asText());
          }
        } else if (t.endsWith("WEBHOOK")) {
          boolean discord = t.startsWith("DISCORD");
          String prefix = discord
            ? "https://discord.com/api/webhooks/"
            : "https://hooks.slack.com/services/";
          check(
            token.startsWith(prefix) ||
              (token.isEmpty() && vault.isDemo() && discord),
            "Invalid webhook credential"
          );
          url = token.isEmpty() ? "http://mock:8080/notify" : token;
          tokenForWebhook(url);
          method = "POST";
          body = JSON.createObjectNode().put(
            discord ? "content" : "text",
            required(c, "text")
          );
        } else {
          method = "POST";
          url = "https://api.openai.com/v1/chat/completions";
          var request = JSON.createObjectNode().put(
            "model",
            required(c, "model")
          );
          if (c.path("jsonResponse").asBoolean()) request
            .putObject("response_format")
            .put("type", "json_object");
          request
            .putArray("messages")
            .addObject()
            .put("role", "user")
            .put("content", t + " " + required(c, "prompt"));
          body = request;
        }
        return http(
          method,
          URI.create(url),
          t.endsWith("WEBHOOK") ? "" : token,
          body
        );
      });
    } finally {
      permits.release();
    }
  }

  void tokenForWebhook(String url) {
    check(!url.contains("..") && !url.contains("@"), "Invalid webhook address");
  }

  static boolean external(InetAddress ip) {
    if (
      ip.isAnyLocalAddress() ||
      ip.isLoopbackAddress() ||
      ip.isLinkLocalAddress() ||
      ip.isSiteLocalAddress() ||
      ip.isMulticastAddress()
    ) return false;
    byte[] b = ip.getAddress();
    int a = b[0] & 255,
      s = b[1] & 255;
    if (b.length == 16) return (
      (a & 224) == 32 && !(a == 32 && (s == 1 || s == 2))
    );
    return (
      a > 0 &&
      a < 224 &&
      !(a == 100 && s >= 64 && s <= 127) &&
      !(a == 198 && (s == 18 || s == 19)) &&
      !(a == 192 && s == 0) &&
      !ip.getHostAddress().equals("168.63.129.16")
    );
  }

  static void redact(JsonNode v) {
    if (v == null) return;
    if (v.isObject()) v.fields().forEachRemaining(entry -> {
      if (
        entry
          .getKey()
          .matches(
            "(?i).*(password|secret|token|api_?key|authorization|cookie).*"
          )
      ) entry.setValue(TextNode.valueOf("[redacted]"));
      else redact(entry.getValue());
    });
    if (v.isArray()) v.forEach(Connectors::redact);
  }

  JsonNode http(
    String method,
    URI uri,
    String token,
    JsonNode body
  ) throws Exception {
    String host = uri.getHost();
    InetAddress[] addresses = InetAddress.getAllByName(host);
    for (var ip : addresses)
      check(
        external(ip) ||
          (vault.isDemo() && host.equals("mock") && uri.getPort() == 8080),
        "Destination blocked"
      );
    DnsResolver pinned = new DnsResolver() {
      public InetAddress[] resolve(String h) throws UnknownHostException {
        if (!host.equalsIgnoreCase(h)) throw new UnknownHostException();
        return addresses;
      }

      public String resolveCanonicalHostname(String h) {
        return host;
      }
    };
    var pool = PoolingHttpClientConnectionManagerBuilder.create()
      .setDefaultConnectionConfig(
        org.apache.hc.client5.http.config.ConnectionConfig.custom()
          .setConnectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
          .build()
      )
      .setDnsResolver(pinned)
      .build();
    try (
      var client = HttpClients.custom()
        .setConnectionManager(pool)
        .disableRedirectHandling()
        .disableAutomaticRetries()
        .disableCookieManagement()
        .build()
    ) {
      var factory = new HttpComponentsClientHttpRequestFactory(client);
      factory.setReadTimeout(12000);
      var req = RestClient.builder()
        .requestFactory(factory)
        .build()
        .method(HttpMethod.valueOf(method))
        .uri(uri)
        .header("User-Agent", "FlowForge/1");
      if (!token.isBlank()) req.headers(h -> h.setBearerAuth(token));
      if (body != null) req.contentType(MediaType.APPLICATION_JSON).body(
        JSON.writeValueAsBytes(body)
      );
      return req.exchange((request, response) -> {
        int code = response.getStatusCode().value();
        if (code >= 300) {
          int delay = 0;
          try {
            delay = Integer.parseInt(
              response.getHeaders().getFirst("Retry-After")
            );
          } catch (Exception ignored) {}
          throw new RemoteError(code, delay);
        }
        byte[] data = response.getBody().readNBytes(131073);
        check(data.length <= 131072, "Response too large");
        String raw = new String(data, StandardCharsets.UTF_8);
        if (!token.isEmpty()) raw = raw.replace(token, "[redacted]");
        JsonNode value;
        try {
          value = JSON.readTree(raw);
        } catch (Exception e) {
          value = TextNode.valueOf(raw);
        }
        redact(value);
        return JSON.createObjectNode()
          .put("statusCode", code)
          .set(
            "body",
            value == null || value.isMissingNode() ? NullNode.instance : value
          );
      });
    }
  }

  JsonNode database(String type, JsonNode c, String secret) throws Exception {
    boolean demo = vault.isDemo() && secret.isEmpty();
    String url = demo
      ? "jdbc:postgresql://demo-db:5432/sample"
      : env.getRequiredProperty("CONNECTOR_DB_URL");
    check(
      !url.equals(env.getProperty("spring.datasource.url")) &&
        !url.contains("/forge"),
      "Reserved database"
    );
    String sql = switch (type) {
      case "POSTGRES_SELECT" -> {
        check(
          Set.of("id", "email").contains(required(c, "column")),
          "Invalid column"
        );
        yield "select id,email from customers where " +
          required(c, "column") +
          "::text=? limit 100";
      }
      case "POSTGRES_UPDATE" -> "update customers set email=? where id=? returning id,email";
      default -> "insert into customers(email) values(?) returning id,email";
    };
    var props = new Properties();
    props.put(
      "user",
      demo ? "sample" : env.getRequiredProperty("CONNECTOR_DB_USER")
    );
    props.put(
      "password",
      demo ? env.getRequiredProperty("DEMO_PASSWORD").trim() : secret
    );
    props.put("connectTimeout", "4");
    props.put("socketTimeout", "10");
    try (
      var connection = DriverManager.getConnection(url, props);
      var ps = connection.prepareStatement(sql)
    ) {
      ps.setQueryTimeout(8);
      ps.setString(1, required(c, type.endsWith("SELECT") ? "value" : "email"));
      if (type.endsWith("UPDATE")) ps.setInt(2, c.get("id").asInt());
      var out = JSON.createObjectNode();
      var items = out.putArray("items");
      try (var rows = ps.executeQuery()) {
        while (rows.next())
          items
            .addObject()
            .put("id", rows.getInt(1))
            .put("email", rows.getString(2));
      }
      return out;
    }
  }

  JsonNode email(JsonNode c, String secret) {
    boolean demo = vault.isDemo() && secret.isEmpty();
    var sender = new org.springframework.mail.javamail.JavaMailSenderImpl();
    sender.setHost(demo ? "mail" : env.getRequiredProperty("SMTP_HOST"));
    sender.setPort(demo ? 1025 : 587);
    var props = sender.getJavaMailProperties();
    for (String key : List.of("timeout", "connectiontimeout", "writetimeout"))
      props.put("mail.smtp." + key, "10000");
    if (!demo) {
      sender.setUsername(env.getRequiredProperty("SMTP_USER"));
      sender.setPassword(secret);
      props.put("mail.smtp.auth", "true");
      props.put("mail.smtp.starttls.required", "true");
      props.put("mail.smtp.ssl.checkserveridentity", "true");
    }
    var msg = new org.springframework.mail.SimpleMailMessage();
    msg.setFrom(demo ? "demo@forge.test" : sender.getUsername());
    msg.setTo(required(c, "to"));
    msg.setSubject(required(c, "subject"));
    msg.setText(required(c, "text"));
    sender.send(msg);
    return JSON.createObjectNode().put("sent", true);
  }
}
