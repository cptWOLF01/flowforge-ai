package com.flowforge.common;

import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

/** Optional deployment adapter for binary artifacts outside the JSON execution store. */
public interface ArtifactStore {
  UUID put(UUID owner, InputStream content, long length) throws IOException;
  InputStream open(UUID owner, UUID artifact) throws IOException;
  void delete(UUID owner, UUID artifact) throws IOException;
}
