import assert from "node:assert/strict";
import { setTimeout as sleep } from "node:timers/promises";
import { execFileSync } from "node:child_process";
assert.equal(process.env.FORGE_TEST_LAB, "1");
const dc = (...args) =>
  execFileSync(
    "docker",
    [
      "compose",
      "-p",
      "forgecheck",
      "-f",
      "docker-compose.yml",
      "-f",
      "infrastructure/isolated.yml",
      ...args,
    ],
    { encoding: "utf8" },
  ).trim();
const sql = (q) =>
  dc(
    "exec",
    "-T",
    "db",
    "psql",
    "-U",
    "forge",
    "-At",
    "-v",
    "ON_ERROR_STOP=1",
    "-c",
    q,
  );
assert.equal(dc("ps", "-q", "api").split("\n").length, 2);
if (new Date().getSeconds() > 48) await sleep(12500);
sql("delete from request_limits where scope like 'auth:%'");
// Alternate replicas inside the private network so the stricter Nginx limit is separate.
const out = dc(
  "exec",
  "-T",
  "web",
  "sh",
  "-c",
  `
 for i in $(seq 1 31); do
   replica=$((i % 2 + 1))
   wget -S -O /dev/null --post-data='{}' --header='X-Forge: 1' "http://forgecheck-api-$replica:8080/api/v1/auth/logout" 2>&1 | grep 'HTTP/' | head -1
 done`,
);
const codes = out
  .split("\n")
  .map((line) => Number(line.match(/HTTP\/[^ ]+ (\d+)/)?.[1]));
assert.deepEqual(codes, [...Array(30).fill(200), 429]);
assert.equal(
  sql(
    "select count(*) from request_limits where scope like 'auth:%' and hits=30",
  ),
  "1",
);
sql("delete from request_limits where scope like 'auth:%'");
console.log("Two API replicas shared one 30-request budget and returned 429");
