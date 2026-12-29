// Read only the two JSON members of the pinned archive. Never run Python or deserialize pickle.
import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { createReadStream, writeFileSync } from "node:fs";
import { createInterface } from "node:readline";
import { gzipSync } from "node:zlib";
import assert from "node:assert/strict";
const archive = process.argv[2] || ".local/workbench.zip";
const hash = createHash("sha256");
for await (const chunk of createReadStream(archive)) hash.update(chunk);
assert.equal(
  hash.digest("hex"),
  "2c1fc53d3ecabada9b61ca4af4db811af71e20a60839cc295a3b2d342c25393b",
);
const groups = new Map(),
  counts = new Map();
let total = 0,
  skipped = 0;
for (const member of ["seed_data.json", "synthesized_data.json"]) {
  const child = spawn(
    process.platform === "win32" ? "tar.exe" : "unzip",
    process.platform === "win32"
      ? ["-xOf", archive, member]
      : ["-p", archive, member],
  );
  const status = new Promise((resolve, reject) => {
    child.once("error", reject);
    child.once("close", resolve);
  });
  let buffer = "";
  for await (const line of createInterface({
    input: child.stdout,
    crlfDelay: Infinity,
  })) {
    if (line === "[" || line === "]") continue;
    buffer += line;
    if (!/^    },?$/.test(line)) continue;
    const row = JSON.parse(buffer.replace(/,$/, ""));
    buffer = "";
    total++;
    const synthetic = member.startsWith("synth");
    const refs =
      synthetic && row.apis?.length
        ? row.apis
        : Array.from(
            row.workflow_code.matchAll(
              /\b(is_workflow_actions_[a-zA-Z0-9_]+)\s*\(/g,
            ),
            (m) => m[1],
          );
    const types = refs
      .map((t) =>
        String(t)
          .replace(/^is_workflow_actions_/, "")
          .replace(/[._-]([a-z])/gi, (_, s) => s.toUpperCase()),
      )
      .map((t) => (/^[a-zA-Z][a-zA-Z0-9_]{0,60}$/.test(t) ? t : "other"));
    if (
      !types.length ||
      types.length > 300 ||
      types.every((t) => t === "other")
    ) {
      skipped++;
      continue;
    }
    for (const t of types) counts.set(t, (counts.get(t) || 0) + 1);
    const topic =
      /\b(ticket|booking|travel|flight|hotel|expense|invoice|receipt|payment|order|customer|sales|project|report|fitness|health|weather|calendar|meeting|reminder|music|video|photo|image|document|contact|location|email|message|notification|shopping|budget|task|file|text|date)s?\b/i
        .exec(row.query)?.[1]
        ?.toLowerCase();
    const key = [
      topic ? topic[0].toUpperCase() + topic.slice(1) : "General",
      types.join(","),
    ].join("\t");
    const stat = groups.get(key) || [0, 0];
    stat[0]++;
    stat[1] += Number(synthetic);
    groups.set(key, stat);
  }
  assert.equal(await status, 0);
  assert.equal(buffer.trim(), "");
  console.log({ member, total, skipped, groups: groups.size });
}
console.log([...counts].sort((a, b) => b[1] - a[1]).slice(0, 60));
assert.equal(total, 110333);
assert.equal(skipped, 421);
assert.equal(groups.size, 107735);
const rows = [...groups]
  .sort((a, b) => b[1][0] - a[1][0])
  .map(([key, [n, s]]) => [n, s, "WorkflowBench - " + key, ""].join("\t"));
writeFileSync(
  "backend/src/main/resources/workflowbench.tsv.gz",
  gzipSync(rows.join("\n"), { level: 9 }),
);
