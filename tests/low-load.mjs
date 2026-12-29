import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
const url =
  process.env.FORGE_TEST_LAB === "1"
    ? "http://127.0.0.1:18098/api/v1/"
    : "http://127.0.0.1:8098/api/v1/";
let Cookie = "";
async function api(path, body) {
  const res = await fetch(url + path, {
    headers: { Cookie, "X-Forge": "1", "Content-Type": "application/json" },
    method: body ? "POST" : "GET",
    body: JSON.stringify(body),
  });
  assert.ok(res.ok, path + " " + res.status);
  if (!Cookie)
    Cookie = res.headers
      .getSetCookie()
      .map((x) => x.split(";")[0])
      .join("; ");
  const raw = await res.text();
  return raw ? JSON.parse(raw) : null;
}
await api("auth/register", {
  email: randomUUID() + "@example.org",
  password: randomUUID(),
});
const g = (await api("templates"))[0];
const path = "workflows/" + (await api("workflows", g)).id;
await api(path + "/publish", {});
const samples = [];
for (let i = 0; i < 50; i++) {
  const { id } = await api(path + "/execute", {});
  for (let j = 0; j < 80; j++) {
    await new Promise((r) => setTimeout(r, 50));
    const run = await api("executions/" + id);
    if (run.finished) {
      assert.equal(run.status, "SUCCEEDED");
      samples.push(Date.parse(run.nodes[0].started) - Date.parse(run.created));
      break;
    }
  }
}
assert.equal(samples.length, 50);
samples.sort((a, b) => a - b);
console.log(
  "Low-load dispatch p50 p95 p99",
  samples[24],
  samples[47],
  samples[49],
);
g.nodes[0].type = "SCHEDULED_TRIGGER";
g.nodes[0].config = { cron: "0/3 * * * * ?", zone: "UTC", misfire: "SKIP" };
const w = "workflows/" + (await api("workflows", g)).id;
await api(w + "/publish", {});
await api(w + "/activate", {});
try {
  await new Promise((r) => setTimeout(r, 11000));
  const runs = (await api("executions")).filter((r) => w.endsWith(r.workflow));
  assert.ok(runs.some((r) => r.status === "SUCCEEDED"));
  console.log("Quartz runs", runs.length);
} finally {
  await api(w + "/deactivate", {});
}
