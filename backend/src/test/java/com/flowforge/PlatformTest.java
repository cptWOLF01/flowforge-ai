package com.flowforge;

import static com.flowforge.common.Data.json;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@org.springframework.test.annotation.DirtiesContext
@SpringBootTest
@Testcontainers
@AutoConfigureMockMvc
class PlatformTest {

  @Container
  static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
    "postgres:17-alpine"
  );

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", postgres::getJdbcUrl);
    r.add("spring.datasource.username", postgres::getUsername);
    r.add("spring.datasource.password", postgres::getPassword);
    r.add("MASTER_KEY", () ->
      java.util.Base64.getEncoder().encodeToString(new byte[32])
    );
  }

  @Autowired
  MockMvc mvc;

  @Autowired
  org.springframework.jdbc.core.JdbcTemplate db;

  @Test
  void auditIsAdminOnlyAndExcludesCredentialValues() throws Exception {
    var auth = mvc
      .perform(
        post("/api/v1/auth/register")
          .header("X-Forge", "1")
          .contentType("application/json")
          .content(
            "{\"email\":\"audit@example.org\",\"password\":\"local-synthetic-test\"}"
          )
      )
      .andExpect(status().isOk())
      .andReturn()
      .getResponse()
      .getCookies();
    String url = "/api/v1/credentials";
    String value = java.util.UUID.randomUUID().toString();
    String body =
      "{\"name\":\"temporary\",\"destination\":\"example.test\",\"secret\":\"" +
      value +
      "\"}";
    var id = json(
      mvc
        .perform(
          post(url)
            .cookie(auth)
            .header("X-Forge", "1")
            .contentType("application/json")
            .content(body)
        )
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString()
    )
      .get("id")
      .asText();
    mvc
      .perform(
        patch(url + "/" + id)
          .cookie(auth)
          .header("X-Forge", "1")
          .contentType("application/json")
          .content(body)
      )
      .andExpect(status().isOk());
    mvc
      .perform(
        delete(url + "/" + id)
          .cookie(auth)
          .header("X-Forge", "1")
      )
      .andExpect(status().isOk());
    String audit = "/api/v1/admin/audit";
    mvc.perform(get(audit).cookie(auth)).andExpect(status().isForbidden());
    db.update(
      "insert into user_roles select id,'ADMIN' from users where email='audit@example.org'"
    );
    var raw = mvc
      .perform(get(audit).cookie(auth))
      .andExpect(status().isOk())
      .andReturn()
      .getResponse()
      .getContentAsString();
    for (String event : java.util.List.of("CREATED", "ROTATED", "DELETED"))
      Assertions.assertTrue(raw.contains("CREDENTIAL_" + event + " " + id));
    Assertions.assertFalse(raw.contains(value));
    var events = json(raw);
    mvc
      .perform(
        get(
          audit +
            "?after=" +
            events
              .get(events.size() - 1)
              .get("id")
              .asLong()
        ).cookie(auth)
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$").isEmpty());
  }

  @Test
  void ownershipAndRevision() throws Exception {
    var auth = mvc
      .perform(
        post("/api/v1/auth/register")
          .header("X-Forge", "1")
          .contentType("application/json")
          .content(
            """
            {"email":"tester@example.org","password":"temporary-test-value"}
            """
          )
      )
      .andExpect(status().isOk())
      .andReturn()
      .getResponse()
      .getCookies();
    String graph = """
    {"name":"Test","schemaVersion":1,"nodes":[{"id":"start","type":"MANUAL_TRIGGER","config":{}}],"edges":[]}
    """;
    String base = "/api/v1/workflows";
    var id = json(
      mvc
        .perform(
          post(base)
            .cookie(auth)
            .header("X-Forge", "1")
            .contentType("application/json")
            .content(graph)
        )
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString()
    )
      .get("id")
      .asText();
    String path = base + "/" + id;
    mvc.perform(get(path)).andExpect(status().isUnauthorized());
    for (int i = 0; i < 2; i++) mvc
      .perform(
        patch(path)
          .cookie(auth)
          .header("X-Forge", "1")
          .contentType("application/json")
          .content("{\"revision\":0,\"draft\":" + graph + "}")
      )
      .andExpect(status().is(i == 0 ? 200 : 409));
    mvc
      .perform(
        post(path + "/publish")
          .cookie(auth)
          .header("X-Forge", "1")
      )
      .andExpect(status().isOk());
    var run = mvc
      .perform(
        post(path + "/execute")
          .cookie(auth)
          .header("X-Forge", "1")
          .contentType("application/json")
          .content("{}")
      )
      .andExpect(status().isAccepted())
      .andReturn()
      .getResponse()
      .getContentAsString();
    String url = "/api/v1/executions/" + json(run).get("id").asText();
    org.awaitility.Awaitility.await()
      .atMost(java.time.Duration.ofSeconds(10))
      .untilAsserted(() ->
        mvc
          .perform(get(url).cookie(auth))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.status").value("SUCCEEDED"))
      );
    mvc
      .perform(get("/api/v1/dashboard").cookie(auth))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.total").value(1));
    mvc
      .perform(get("/api/v1/executions").cookie(auth))
      .andExpect(status().isOk());
  }
}
