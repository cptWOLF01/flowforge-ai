package com.flowforge.credentials;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;

/** Operator-projected secrets. No client-supplied absolute paths or caches. */
public final class MountedSecrets {

  private final Path root;

  public MountedSecrets(String directory) {
    root = directory.isBlank() ? null : Path.of(directory);
  }

  public String read(UUID owner, String destination, String alias) {
    if (
      root == null ||
      !destination.matches("[a-zA-Z0-9][a-zA-Z0-9.-]{0,252}") ||
      !alias.matches("[a-zA-Z0-9_-]{1,80}")
    ) throw new IllegalArgumentException(
      "Invalid or disabled secret reference"
    );
    try {
      Path file = root
        .toRealPath()
        .resolve(owner.toString())
        .resolve(destination)
        .resolve(alias);
      if (
        !file.equals(file.toRealPath()) ||
        !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
      ) throw new IOException();
      try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
        byte[] raw = in.readNBytes(16385);
        String value = new String(raw, StandardCharsets.UTF_8).stripTrailing();
        if (raw.length > 16384 || value.isBlank()) throw new IOException();
        return value;
      }
    } catch (IOException ex) {
      throw new IllegalArgumentException("Mounted credential unavailable");
    }
  }
}
