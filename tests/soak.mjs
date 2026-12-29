// Run only against the disposable local two-replica lab. One simulated host
// contains an API and a worker. The proxy and database survive both outages.
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import { randomUUID } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";
import assert from "node:assert/strict";
assert.equal(process.env.FORGE_TEST_LAB, "1");
const seconds = Number(process.env.SOAK_SECONDS || 600);
const rate = Number(process.env.SOAK_RATE || 10);
assert.ok(Number.isInteger(seconds) && seconds >= 240 && seconds <= 780);
assert.ok(Number.isInteger(rate) && rate >= 2 && rate <= 30);
const run = promisify(execFile);
const docker = async (...args) =>
  (
    await run("docker", args, { timeout: 45000, maxBuffer: 8 << 20 })
  ).stdout.trim();
const project = "forgecheck";
const compose = (...args) =>
  docker(
    "compose",
    "-p",
    project,
    "-f",
    "docker-compose.yml",
    "-f",
    "infrastructure/isolated.yml",
    ...args,
  );
const sql = (q) =>
  compose(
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
const hosts = [];
for (const index of [1, 2]) {
  const pair = [];
  for (const service of ["api", "worker"]) {
    const id = await docker(
      "ps",
      "--filter",
      "label=com.docker.compose.project=" + project,
      "--filter",
      "label=com.docker.compose.service=" + service,
      "--filter",
      "label=com.docker.compose.container-number=" + index,
      "--filter",
      "health=healthy",
      "--format",
      "{{.ID}}",
    );
    assert.match(id, /^[0-9a-f]{12}$/);
    pair.push(id);
  }
  hosts.push(pair);
}
const base = "http://127.0.0.1:18098/api/v1/";
let retries = 0,
  quota = 0;
const workflows = [];
const timings = [];
const ids = new Set();
async function account() {
  let cookie = "";
  async function request(path, body, key) {
    for (let i = 0; i < 8; i++) {
      const response = await fetch(base + path, {
        method: body ? "POST" : "GET",
        body: JSON.stringify(body),
        signal: AbortSignal.timeout(12000),
        headers: {
          Cookie: cookie,
          "Content-Type": "application/json",
          "X-Forge": "1",
          ...(key ? { "Idempotency-Key": key } : {}),
        },
      }).catch((e) => {
        if (!key) throw e;
        return null;
      });
      const raw = await response?.text();
      if (response?.ok) {
        if (!cookie)
          cookie = response.headers
            .getSetCookie()
            .map((c) => c.split(";")[0])
            .join("; ");
        return JSON.parse(raw);
      }
      if (path === "auth/register" && response?.status === 429) {
        await sleep(10000);
        continue;
      }
      const full =
        response?.status === 400 && raw.includes("Run quota exceeded");
      if (
        !key ||
        (response && ![502, 503, 504].includes(response.status) && !full)
      )
        throw Error(path + " failed " + response?.status);
      if (full) quota++;
      else retries++;
      await sleep(Math.min(2000, 150 * 2 ** i));
    }
    throw Error("Retry budget exhausted " + path);
  }
  await request("auth/register", {
    email: randomUUID() + "@example.test",
    password: randomUUID(),
  });
  const graph = (await request("templates"))[0];
  assert.equal(graph.nodes.length, 5);
  const paths = [];
  for (const slow of [false, true]) {
    if (slow) graph.nodes[1].config.url = "http://mock:8080/slow";
    const { id } = await request("workflows", graph);
    assert.match(id, /^[a-f0-9-]{36}$/);
    workflows.push(id);
    const path = "workflows/" + id;
    await request(path + "/publish", {});
    paths.push(path + "/execute");
  }
  return async (slow, replay) => {
    const key = randomUUID();
    const started = performance.now();
    const send = () => request(paths[slow ? 1 : 0], {}, key);
    const [a, b] = await Promise.all([send(), replay ? send() : null]);
    if (replay) assert.equal(a.id, b.id);
    assert.ok(!ids.has(a.id));
    ids.add(a.id);
    timings.push(performance.now() - started);
  };
}
const clients = await Promise.all([account(), account()]);
const scope =
  "workflow in (" + workflows.map((id) => "'" + id + "'").join(",") + ")";
const stats = async () =>
  JSON.parse(
    await sql(`select json_build_object('total',count(*),
 'ok',count(*) filter(where status='SUCCEEDED'),'pending',count(*) filter(where finished is null),
 'p95ms',round((percentile_disc(0.95) within group(order by extract(epoch from finished-created)*1000))::numeric))
 from workflow_executions where ${scope}`),
  );
const start = performance.now();
const elapsed = () => Math.round(performance.now() - start);
const log = (event, data) =>
  console.log(JSON.stringify({ event, ms: elapsed(), ...data }));
const pending = new Set();
let failure,
  submitted = 0,
  duplicates = 0;
function submit(client, slow, replay) {
  const task = client(slow, replay)
    .catch((err) => {
      failure ??= err;
    })
    .finally(() => pending.delete(task));
  pending.add(task);
  submitted++;
  if (replay) duplicates++;
}
const windows = [];
async function outages() {
  for (const [index, at] of [seconds * 0.25, seconds * 0.65].entries()) {
    await sleep(Math.max(0, at * 1000 - elapsed()));
    if (failure) return;
    const pair = hosts[index];
    // Force long reads onto both workers just before the simulated power loss.
    for (const client of clients)
      for (let i = 0; i < 4; i++) submit(client, true, true);
    const deadline = elapsed() + 18000;
    while (elapsed() < deadline) {
      const active =
        await sql(`select count(distinct j.worker) from execution_jobs j join workflow_executions e on e.id=j.run
     where j.node='n1' and j.lease>now() and e.workflow in ('${workflows[1]}','${workflows[3]}')`);
      if (active === "2") break;
      await sleep(250);
    }
    const before = await stats();
    try {
      await docker("kill", ...pair);
      const down = elapsed();
      const accepted = ids.size;
      log("host-down", { host: index + 1, ...before });
      await sleep(45000);
      const after = await stats();
      const window = {
        host: index + 1,
        downtimeMs: elapsed() - down,
        accepted: ids.size - accepted,
        completed: after.ok - before.ok,
      };
      windows.push(window);
      log("survivor", window);
    } finally {
      await docker("start", ...pair);
    }
    const until = elapsed() + 90000;
    for (;;) {
      const health = await docker(
        "inspect",
        "-f",
        "{{.State.Health.Status}}",
        ...pair,
      );
      if (health.split(/\s+/).every((x) => x === "healthy")) break;
      assert.ok(elapsed() < until, "Replica pair did not rejoin");
      await sleep(2000);
    }
    log("rejoined", { host: index + 1 });
  }
}
const faults = outages().catch((e) => {
  failure ??= e;
});
let nextSample = 30000;
let peak = 0;
for (let tick = 0; tick < seconds * rate && !failure; tick++) {
  await sleep(Math.max(0, (tick * 1000) / rate - elapsed()));
  if (pending.size >= 64) await Promise.race(pending);
  submit(clients[tick % clients.length], false, tick % 10 === 0);
  if (elapsed() >= nextSample) {
    const snapshot = await stats();
    peak = Math.max(peak, snapshot.pending);
    log("sample", { ...snapshot, retries, quota });
    nextSample += 30000;
  }
}
await faults;
await Promise.all(pending);
if (failure) throw failure;
let result = await stats();
for (let i = 0; result.pending && i < 90; i++) {
  await sleep(1000);
  result = await stats();
}
const attempts = JSON.parse(
  await sql(`with steps as (
 select n.run,n.node,count(*) filter(where a.status='SUCCEEDED') successes,
 count(*) filter(where a.status='EXPIRED') expired
 from workflow_executions e join node_executions n on e.id=n.run
 left join node_execution_attempts a using(run,node) where ${scope} group by n.run,n.node)
 select json_build_object('nodes',count(*),'badSteps',count(*) filter(where successes<>1),'expired',sum(expired)) from steps`),
);
timings.sort((a, b) => a - b);
log("summary", {
  submitted,
  duplicates,
  retries,
  quota,
  peakSampledPending: peak,
  acceptP95ms: Math.round(timings[Math.ceil(timings.length * 0.95) - 1]),
  ...result,
  ...attempts,
  windows,
});
assert.equal(result.total, submitted);
assert.equal(result.ok, submitted);
assert.equal(attempts.nodes, 5 * submitted);
assert.equal(attempts.badSteps, 0);
assert.ok(attempts.expired > 0);
assert.equal(windows.length, 2);
assert.ok(windows.every((w) => w.accepted > 0 && w.completed > 0));
