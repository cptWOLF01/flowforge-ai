// Destructive only inside the dedicated, local forgecheck Compose project.
import { randomUUID } from "node:crypto";
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { setTimeout as sleep } from "node:timers/promises";
assert.equal(process.env.FORGE_TEST_LAB, "1", "Use the dedicated lab");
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
    { encoding: "utf8", timeout: 65000 },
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
for (const name of ["api", "worker"])
  assert.equal(dc("ps", "-q", name).split("\n").length, 2);
assert.equal(
  sql("select count(*) from execution_jobs"),
  "0",
  "Requires idle lab",
);
const base = "http://127.0.0.1:18098/api/v1/";
async function account() {
  let cookie = "";
  async function api(path, body, status = 200) {
    const response = await fetch(base + path, {
      headers: {
        Cookie: cookie,
        "Content-Type": "application/json",
        "X-Forge": "1",
      },
      method: body ? "POST" : "GET",
      body: JSON.stringify(body),
      signal: AbortSignal.timeout(10000),
    });
    const raw = await response.text();
    assert.equal(response.status, status, path + " " + raw.slice(0, 130));
    if (!cookie)
      cookie = response.headers
        .getSetCookie()
        .map((h) => h.split(";")[0])
        .join("; ");
    return raw ? JSON.parse(raw) : null;
  }
  await api("auth/register", {
    email: randomUUID() + "@example.org",
    password: randomUUID(),
  });
  return api;
}
const api = await account(),
  outsider = await account();
const wait = async (fn, ms = 85000) => {
  const until = Date.now() + ms;
  while (Date.now() < until) {
    const value = await fn();
    if (value) return value;
    await sleep(200);
  }
  throw Error("Timeout: " + fn.toString().slice(0, 130));
};
const status = async (path, want) =>
  wait(async () => {
    const r = await api(path);
    return r.status === want ? r : null;
  });
async function publish(type, config) {
  const graph = {
    name: "Lab " + randomUUID(),
    schemaVersion: 1,
    nodes: ["MANUAL_TRIGGER", type, "LOG"].map((t, i) => ({
      id: ["start", "action", "end"][i],
      type: t,
      position: { x: i * 240, y: 50 },
      config: i === 1 ? config : {},
    })),
    edges: [
      { id: "a", source: "start", target: "action" },
      { id: "b", source: "action", target: "end" },
    ],
  };
  const p = "workflows/" + (await api("workflows", graph)).id;
  await api(p + "/publish", {});
  return async () => "executions/" + (await api(p + "/execute", {}, 202)).id;
}
const slow = await publish("HTTP_REQUEST", {
  method: "GET",
  url: "http://mock:8080/slow",
});
const active = (path) =>
  wait(async () =>
    (await api(path)).nodes.some(
      (n) => n.node === "action" && n.status === "RUNNING",
    ),
  );
const paths = await Promise.all(Array.from({ length: 6 }, () => slow()));
await wait(
  () =>
    sql(
      "select count(*) from execution_jobs where lease>now() and node='action'",
    ) === "4",
);
assert.equal(sql("select count(*) from execution_jobs where lease>now()"), "4");
await Promise.all(paths.map((p) => status(p, "SUCCEEDED")));
assert.equal(
  sql(
    "select count(distinct worker) from node_execution_attempts where node='action' and run in (" +
      paths.map((p) => "'" + p.split("/")[1] + "'").join(",") +
      ")",
  ),
  "2",
);
console.log("Two workers shared the account limit of four leases");
const pause = await slow();
await active(pause);
await api(pause + "/pause", {});
await status(pause, "PAUSING");
await api(pause + "/restart", {}, 400);
const paused = await status(pause, "PAUSED");
assert.equal(paused.nodes.find((n) => n.node === "end").attempts, 0);
await api(pause + "/resume", {});
await status(pause, "SUCCEEDED");
const cancel = await slow();
await active(cancel);
await api(cancel + "/cancel", {});
await status(cancel, "CANCEL_REQUESTED");
const stopped = await status(cancel, "CANCELLED");
assert.equal(stopped.nodes.find((n) => n.node === "end").attempts, 0);
console.log(
  "Pause and cancel drained active requests without downstream execution",
);
const outage = await slow();
await active(outage);
try {
  dc("stop", "-t", "1", "db");
  const down = await fetch(base + "auth/me", {
    signal: AbortSignal.timeout(12000),
  }).catch(() => null);
  assert.ok(!down || !down.ok);
  // Keep the database offline through multiple lease and pool timeout cycles.
  await sleep(38000);
} finally {
  dc("start", "db");
}
await wait(async () => {
  try {
    return (await api("auth/me")).email;
  } catch {
    return false;
  }
});
const recovered = await status(outage, "SUCCEEDED");
assert.equal(recovered.nodes.find((n) => n.node === "action").attempts, 2);
assert.equal(recovered.nodes.find((n) => n.node === "start").attempts, 1);
console.log("PostgreSQL stopped across lease expiry and the read resumed");
const subject = "receipt-" + randomUUID();
const mail = await publish("SMTP_EMAIL", {
  to: "receiver@example.test",
  subject,
  text: "Local delivery verification",
});
const messages = async () =>
  (
    await (await fetch("http://127.0.0.1:18026/api/v1/messages")).json()
  ).messages.filter((m) => m.Subject === subject);
const cleanup =
  "drop trigger if exists lab_fault on execution_logs; drop function if exists lab_delay()";
sql(cleanup);
let run;
try {
  sql(
    "create function lab_delay() returns trigger language plpgsql as $$ begin if new.node='action' then perform pg_sleep(20); end if; return new;end $$; create trigger lab_fault before insert on execution_logs for each row execute function lab_delay()",
  );
  run = await mail();
  await wait(async () => (await messages()).length === 1);
  assert.equal(
    sql("select count(*) from execution_jobs where dispatched_at is not null"),
    "1",
  );
  dc("kill", "worker");
  // Force the interrupted transaction to roll back even if the server is still sleeping.
  sql(
    "select pg_terminate_backend(pid) from pg_stat_activity where datname=current_database() and wait_event='PgSleep' and query like '/* successful checkpoint */%'",
  );
} finally {
  sql(cleanup);
  dc("start", "worker");
}
const review = await status(run, "NEEDS_REVIEW");
const step = review.nodes.find((n) => n.node === "action");
assert.equal(step.attempts, 1);
const decision = {
  decision: "APPLIED",
  attemptId: step.attempt_id,
  output: { sent: true },
};
const reviewPath = run + "/review/action";
await outsider(reviewPath, decision, 404);
await api(run + "/retry", {}, 400);
await api(run + "/restart", {}, 400);
await api(reviewPath, { ...decision, attemptId: -1 }, 400);
await api(reviewPath, decision);
await api(reviewPath, decision, 400);
const final = await status(run, "SUCCEEDED");
assert.deepEqual(final.nodes.find((n) => n.node === "end").input, {
  sent: true,
});
assert.equal((await messages()).length, 1);
console.log(
  "One Mailpit receipt after a crash before checkpoint, scoped reconciliation and no resend",
);
