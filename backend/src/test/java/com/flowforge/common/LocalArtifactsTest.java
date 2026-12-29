package com.flowforge.common;

import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.nio.file.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalArtifactsTest {

  @Test
  void scopedAtomicPublication(@TempDir Path dir) throws Exception {
    var store = new LocalArtifacts(dir.toString(), 4);
    var owner = UUID.randomUUID();
    var other = UUID.randomUUID();
    byte[] data = { 1, 2, 3 };
    for (int length : new int[] { -1, 2, 4, 5 })
      assertThrows(IOException.class, () ->
        store.put(owner, new ByteArrayInputStream(data), length)
      );
    try (var files = Files.list(dir)) {
      assertEquals(0, files.count());
    }
    var id = store.put(owner, new ByteArrayInputStream(data), data.length);
    store.delete(other, id);
    assertThrows(IOException.class, () -> store.open(other, id));
    try (var in = new LocalArtifacts(dir.toString(), 4).open(owner, id)) {
      assertArrayEquals(data, in.readAllBytes());
    }
    store.delete(owner, id);
    assertThrows(IOException.class, () -> store.open(owner, id));
  }
}
