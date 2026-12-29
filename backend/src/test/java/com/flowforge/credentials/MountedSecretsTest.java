package com.flowforge.credentials;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MountedSecretsTest {

  @Test
  void rotationAndIsolation(@TempDir Path root) throws Exception {
    var secrets = new MountedSecrets(root.toString());
    UUID user = UUID.randomUUID();
    String dest = "mail.example.test";
    Path file = Files.createDirectories(
      root.resolve(user.toString()).resolve(dest)
    ).resolve("primary");
    Files.writeString(file, "sample-one");
    assertEquals("sample-one", secrets.read(user, dest, "primary"));
    Files.writeString(file, "sample-two");
    assertEquals("sample-two", secrets.read(user, dest, "primary"));
    assertThrows(IllegalArgumentException.class, () ->
      secrets.read(UUID.randomUUID(), dest, "primary")
    );
    assertThrows(IllegalArgumentException.class, () ->
      secrets.read(user, "other", "primary")
    );
    assertThrows(IllegalArgumentException.class, () ->
      secrets.read(user, dest, "../primary")
    );
    assertThrows(IllegalArgumentException.class, () ->
      secrets.read(user, "..", "primary")
    );
    assertThrows(IllegalArgumentException.class, () ->
      new MountedSecrets("").read(user, dest, "primary")
    );
  }
}
