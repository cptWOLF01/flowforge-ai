// Disposable forgecheck only. Keep submitting for two accounts during a worker restart.
import { randomUUID } from "node:crypto";
import { execFileSync } from "node:child_process";
import { setTimeout as sleep } from "node:timers/promises";
import assert from "node:assert/strict";
assert.equal(process.env.FORGE_TEST_LAB, "1");
const docker = (...args) =>
  execFileSync("docker", args, { encoding: "utf8", timeout: 60000 }).trim();
const workers = docker(
  "ps",
  "--filter",
  "label=com.docker.compose.project=forgecheck",
  "--filter",
  "label=com.docker.compose.service=worker",
  "--format",
  "{{.ID}}",
).split(/\r?\n/);
assert.equal(workers.length, 2);
const base = "http://127.0.0.1:18098/api/v1/";
const workflows = [];
async function tenant() {
  let cookie = "";
  async function request(path, body, key, retries = 2) {
    const res = await fetch(base + path, {
      method: body ? "POST" : "GET",
      signal: AbortSignal.timeout(12000),
      headers: {
        "Content-Type": "application/json",
        "X-Forge": "1",
        Cookie: cookie,
        ...(key ? { "Idempotency-Key": key } : {}),
      },
      body: JSON.stringify(body),
    });
    if (path === "auth/register" && res.status === 429 && retries > 0) {
      await res.body?.cancel();
      await sleep(1000 * Number(res.headers.get("Retry-After") || 10));
      return request(path, body, key, retries - 1);
    }
    assert.ok(res.ok, path + " " + res.status);
    if (!cookie)
      cookie = res.headers
        .getSetCookie()
        .map((v) => v.split(";")[0])
        .join("; ");
    return res.json();
  }
  await request("auth/register", {
    email: randomUUID() + "@example.test",
    password: randomUUID(),
  });
  const graph = (await request("templates"))[0];
  const { id } = await request("workflows", graph);
  assert.match(id, /^[a-f0-9-]{36}$/);
  workflows.push(id);
  const path = "workflows/" + id;
  await request(path + "/publish", {});
  return async (key) => {
    const send = () => request(path + "/execute", {}, key);
    const [a, b] = await Promise.all([send(), send()]);
    assert.equal(a.id, b.id);
    return a.id;
  };
}
const accounts = await Promise.all([tenant(), tenant()]);
const runs = new Set();
const sql = (q) =>
  docker(
    "exec",
    "forgecheck-db-1",
    "psql",
    "-U",
    "forge",
    "-At",
    "-v",
    "ON_ERROR_STOP=1",
    "-c",
    q,
  );
const start = Date.now();
let stopped = false;
const seconds = Number(process.env.ROLLING_SECONDS || 120);
assert.ok(seconds >= 60 && seconds <= 600);
try {
  for (let wave = 0; Date.now() - start < seconds * 1000; wave++) {
    const submissions = accounts.flatMap((send) =>
      Array.from({ length: 5 }, () => send(randomUUID())),
    );
    if (wave === 2) {
      await sleep(150);
      stopped = true;
      docker("kill", workers[0]);
    }
    const ids = await Promise.all(submissions);
    for (const id of ids) {
      assert.match(id, /^[a-f0-9-]{36}$/);
      assert.ok(!runs.has(id));
      runs.add(id);
    }
    if (wave === 12) {
      docker("start", workers[0]);
      stopped = false;
    }
    if (wave % 10 === 0) console.log("Submitted", runs.size, "unique runs");
    await sleep(1800);
  }
} finally {
  if (stopped) docker("start", workers[0]);
}
const ids = workflows.map((id) => "'" + id + "'").join(",");
const query =
  "select count(*) from workflow_executions where status='SUCCEEDED' and workflow in (" +
  ids +
  ")";
for (let i = 0; i < 45 && Number(sql(query)) !== runs.size; i++)
  await sleep(1000);
assert.equal(Number(sql(query)), runs.size);
assert.equal(
  Number(
    sql(
      "select count(*) from workflow_executions where workflow in (" +
        ids +
        ")",
    ),
  ),
  runs.size,
);
assert.equal(
  sql(
    "select count(*) from (select run,node from node_execution_attempts where run in (select id from workflow_executions where workflow in (" +
      ids +
      ")) and status='SUCCEEDED' group by run,node having count(*)>1) dup",
  ),
  "0",
);
console.log(
  runs.size,
  "runs succeeded, duplicate submissions collapsed, one successful attempt per node across rolling worker loss",
);
