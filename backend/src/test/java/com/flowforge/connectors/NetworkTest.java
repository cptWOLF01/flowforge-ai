package com.flowforge.connectors;

import static com.flowforge.common.Data.*;
import static org.junit.jupiter.api.Assertions.*;

import java.net.InetAddress;
import org.junit.jupiter.api.Test;

class NetworkTest {

  @Test
  void blockedRanges() throws Exception {
    for (String address : new String[] {
      "127.0.0.1",
      "169.254.169.254",
      "10.0.1.2",
      "172.17.0.1",
      "192.168.1.1",
      "::1",
      "fe80::1",
      "fd00::1",
      "100.64.0.1",
      "::ffff:127.0.0.1",
    })
      assertFalse(Connectors.external(InetAddress.getByName(address)));
  }

  @Test
  void stripNestedSecrets() {
    var body = json(
      """
      {"items":[{"access_token":"test","name":"safe"}]}
      """
    );
    Connectors.redact(body);
    assertEquals("[redacted]", body.at("/items/0/access_token").asText());
    assertEquals("safe", body.at("/items/0/name").asText());
  }
}
