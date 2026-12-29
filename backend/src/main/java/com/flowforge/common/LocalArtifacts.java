package com.flowforge.common;

import java.io.*;
import java.nio.file.*;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Dedicated operator-owned directory. Only UUID pairs can address stored objects. */
@Component
@ConditionalOnProperty(name = "ARTIFACT_DIR")
public final class LocalArtifacts implements ArtifactStore {

  private final Path root;
  private final long limit;

  public LocalArtifacts(
    @Value("${ARTIFACT_DIR}") String directory,
    @Value("${ARTIFACT_MAX_BYTES:67108864}") long limit
  ) throws IOException {
    Path path = Path.of(directory);
    if (!path.isAbsolute() || limit < 1) throw new IllegalArgumentException(
      "Invalid artifact settings"
    );
    root = Files.createDirectories(path).toRealPath();
    this.limit = limit;
  }

  private Path object(UUID owner, UUID artifact) {
    return root.resolve(owner + "-" + artifact);
  }

  public UUID put(
    UUID owner,
    InputStream input,
    long length
  ) throws IOException {
    if (length < 0 || length > limit) throw new IOException(
      "Invalid artifact size"
    );
    UUID id = UUID.randomUUID();
    Path staging = Files.createTempFile(root, ".upload-", ".part");
    try {
      try (
        var out = Files.newOutputStream(
          staging,
          LinkOption.NOFOLLOW_LINKS,
          StandardOpenOption.WRITE
        )
      ) {
        byte[] buffer = new byte[32768];
        long remaining = length;
        while (remaining > 0) {
          int n = input.read(
            buffer,
            0,
            (int) Math.min(buffer.length, remaining)
          );
          if (n < 0) throw new EOFException("Short artifact");
          out.write(buffer, 0, n);
          remaining -= n;
        }
        if (input.read() != -1) throw new IOException(
          "Unexpected artifact data"
        );
      }
      Files.move(staging, object(owner, id), StandardCopyOption.ATOMIC_MOVE);
      return id;
    } finally {
      Files.deleteIfExists(staging);
    }
  }

  public InputStream open(UUID owner, UUID artifact) throws IOException {
    return Files.newInputStream(
      object(owner, artifact),
      LinkOption.NOFOLLOW_LINKS
    );
  }

  public void delete(UUID owner, UUID artifact) throws IOException {
    Files.deleteIfExists(object(owner, artifact));
  }
}
