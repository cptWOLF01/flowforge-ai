// Compare the same number of completed fixed-size bursts on each build.
import { readFileSync } from "node:fs";
import assert from "node:assert/strict";

const file = process.argv[2] ?? "docs/cluster-bursts.csv";
const [header, ...lines] = readFileSync(file, "utf8").trim().split(/\r?\n/);
const fields = header.split(",");
const rows = lines.map((line) => {
  const values = line.split(",");
  assert.equal(values.length, fields.length);
  return Object.fromEntries(
    fields.map((name, i) => [name, i ? Number(values[i]) : values[i]]),
  );
});
const groups = ["before", "after"].map((build) => {
  const all = rows.filter((r) => r.build === build);
  assert.deepEqual(
    all.map((r) => r.burst),
    [0, 1, 2, 3, 4, 5],
  );
  for (const row of all) {
    assert.equal(row.included, Number(row.burst > 0));
    assert.equal(row.failures, 0);
    assert.ok(
      Math.abs(row.elapsed_seconds * row.workflows_per_second - 100) < 0.001,
    );
    for (const metric of ["accept", "duration", "dispatch", "http"]) {
      const [p50, p95, p99] = [50, 95, 99].map(
        (p) => row[metric + "_p" + p + "_ms"],
      );
      assert.ok(p50 >= 0 && p50 <= p95 && p95 <= p99);
    }
  }
  return all.filter((row) => row.included);
});
assert.equal(rows.length, 12);
for (const name of fields.slice(3).filter((field) => field !== "failures")) {
  const [before, after] = groups.map(
    (group) => group.map((row) => row[name]).sort((a, b) => a - b)[2],
  );
  console.log(
    name,
    before,
    after,
    ((after / before - 1) * 100).toFixed(1) + "%",
  );
}
