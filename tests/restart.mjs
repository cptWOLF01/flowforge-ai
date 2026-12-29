import { randomUUID } from "node:crypto";
import { execFileSync } from "node:child_process";
import assert from "node:assert/strict";
const docker = (...args) =>
  execFileSync(
    "docker",
    [
      "compose",
      ...(process.env.FORGE_TEST_LAB === "1"
        ? [
            "-p",
            "forgecheck",
            "-f",
            "docker-compose.yml",
            "-f",
            "infrastructure/isolated.yml",
          ]
        : []),
      ...args,
    ],
    { encoding: "utf8" },
  );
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
const delay = (ms) => new Promise((r) => setTimeout(r, ms));
assert.equal(
  docker(
    "exec",
    "-T",
    "db",
    "psql",
    "-U",
    "forge",
    "-Atc",
    "select count(*) from execution_jobs",
  ).trim(),
  "0",
  "Requires idle local stack",
);
await api("auth/register", {
  email: randomUUID() + "@example.org",
  password: randomUUID(),
});
const g = (await api("templates"))[0];
g.nodes[1].config.url = "http://mock:8080/slow";
const path = "workflows/" + (await api("workflows", g)).id;
await api(path + "/publish", {});
const { id } = await api(path + "/execute", {});
const detail = () => api("executions/" + id);
for (let i = 0; i < 100; i++) {
  if (
    (await detail()).nodes.some(
      (n) => n.node === "n1" && n.status === "RUNNING",
    )
  )
    break;
  await delay(100);
}
assert.ok(
  (await detail()).nodes.some((n) => n.node === "n1" && n.status === "RUNNING"),
);
try {
  docker("kill", "worker");
} finally {
  docker("start", "worker");
}
for (let i = 0; i < 90; i++) {
  const run = await detail();
  if (run.finished) break;
  await delay(1000);
}
const r = await detail();
console.log(
  r.status,
  r.nodes.map((n) => [n.node, n.status, n.attempts]),
);
assert.equal(r.status, "SUCCEEDED");
assert.equal(r.nodes.find((n) => n.node === "trigger").attempts, 1);
assert.equal(r.nodes.find((n) => n.node === "n1").attempts, 2);
