// Offline extraction. Never evaluate or persist imported parameters, prompts, code or names.
import { createReadStream, writeFileSync } from "node:fs";
import { createInterface } from "node:readline";
import { gzipSync } from "node:zlib";
import { createHash } from "node:crypto";
import assert from "node:assert/strict";

const input = createReadStream(process.argv[2] || ".local/automation.jsonl");
const hash = createHash("sha256");
const lines = createInterface({ input, crlfDelay: Infinity });
input.on("data", (b) => hash.update(b));
const groups = new Map();
let rows = 0,
  generated = 0,
  skipped = 0;
for await (const line of lines) {
  rows++;
  try {
    const row = JSON.parse(line);
    if (row.is_generated) generated++;
    const graph = JSON.parse(row.output);
    assert.match(row.category, /^[a-zA-Z &-]{1,60}$/);
    const types = [],
      names = new Map();
    for (const n of graph.nodes) {
      const type = String(n.type).split(".").pop();
      if (type === "stickyNote") continue;
      names.set(n.name, types.length);
      types.push(/^[a-zA-Z][a-zA-Z0-9_-]{0,44}$/.test(type) ? type : "other");
    }
    assert(types.length && types.length <= 300);
    const links = new Set();
    for (const [name, ports] of Object.entries(graph.connections || {})) {
      if (!names.has(name) || !Array.isArray(ports?.main)) continue;
      ports.main.forEach((edges, port) => {
        if (Array.isArray(edges))
          for (const edge of edges) {
            if (names.has(edge?.node))
              links.add(
                [names.get(name), port, names.get(edge.node)].join(":"),
              );
          }
      });
    }
    const key = [
      row.category,
      types.join(","),
      [...links].sort().join(","),
    ].join("\t");
    const stats = groups.get(key) || [0, 0];
    stats[0]++;
    if (row.is_generated) stats[1]++;
    groups.set(key, stats);
  } catch {
    skipped++;
  }
}
const sha256 = hash.digest("hex");
console.log({ rows, generated, skipped, patterns: groups.size, sha256 });
assert.equal(rows, 131648, "Incomplete source");
assert.equal(
  sha256,
  "7f0047282895a7869ebb861642315bfe83b13272644f411d32f031cb368c2b32",
  "Unexpected source revision",
);
assert.equal(skipped, 0);
assert.equal(groups.size, 17257);
const sorted = [...groups].sort((a, b) => b[1][0] - a[1][0]);
const out = sorted
  .map(([key, [count, synthetic]]) => [count, synthetic, key].join("\t"))
  .join("\n");
writeFileSync(
  "backend/src/main/resources/patterns.tsv.gz",
  gzipSync(out, { level: 9 }),
);
