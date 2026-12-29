import https from "node:https";
import { execFileSync } from "node:child_process";
import { mkdirSync, writeFileSync, readFileSync } from "node:fs";
import { randomUUID } from "node:crypto";
import assert from "node:assert/strict";
const ca = readFileSync(".local/tls/cert.pem");
let cookies = "";
const request = (path, data, expected = 200, headers = {}) =>
  new Promise((resolve, reject) => {
    const req = https.request(
      {
        hostname: "127.0.0.1",
        port: 18198,
        ca,
        path,
        method: data ? "POST" : "GET",
        headers: {
          Cookie: cookies,
          "X-Forge": "1",
          "Content-Type": "application/json",
          ...headers,
        },
      },
      (res) => {
        const chunks = [];
        res.on("data", (b) => chunks.push(b));
        res.on("end", () => {
          try {
            assert.equal(res.statusCode, expected, path);
            assert.ok(res.headers["strict-transport-security"]);
            const values = res.headers["set-cookie"];
            if (values) {
              assert.equal(values.length, 2);
              for (const v of values) {
                assert.match(v, /; Secure/i);
                assert.match(v, /HttpOnly/i);
                assert.match(v, /SameSite=Strict/i);
              }
              cookies = values.map((v) => v.split(";")[0]).join("; ");
            }
            const raw = Buffer.concat(chunks).toString();
            resolve(
              (expected === 200 || expected === 202) && raw
                ? JSON.parse(raw)
                : null,
            );
          } catch (e) {
            reject(e);
          }
        });
      },
    );
    req.on("error", reject);
    req.end(data ? JSON.stringify(data) : undefined);
  });
const email = randomUUID() + "@example.org";
await request("/api/v1/auth/register", {
  email,
  password: randomUUID(),
});
await request("/api/v1/auth/me");
const sql = (q) =>
  execFileSync(
    "docker",
    [
      "compose",
      "-p",
      "forgelocked",
      "-f",
      "docker-compose.yml",
      "-f",
      "infrastructure/locked.yml",
      "exec",
      "-T",
      "db",
      "psql",
      "-U",
      "forge",
      "-Atc",
      q,
    ],
    { encoding: "utf8" },
  ).trim();
const owner = sql("select id from users where email='" + email + "'");
assert.match(owner, /^[0-9a-f-]{36}$/);
const folder = ".local/projected/" + owner + "/webhook-trigger";
mkdirSync(folder, { recursive: true });
const dummy = randomUUID();
writeFileSync(folder + "/sample", dummy, { flag: "wx" });
const credential = {
  name: "Local mount",
  destination: "webhook-trigger",
  secretRef: "sample",
};
const created = await request("/api/v1/credentials", credential);
await request("/api/v1/credentials/" + created.id + "/test", {});
const listed = await request("/api/v1/credentials");
assert.equal(listed[0].mounted, true);
assert.ok(!JSON.stringify(listed).includes(dummy));
writeFileSync(folder + "/sample", "");
await request("/api/v1/credentials/" + created.id + "/test", {}, 400);
writeFileSync(folder + "/sample", randomUUID());
await request("/api/v1/credentials/" + created.id + "/test", {});
await request(
  "/api/v1/credentials",
  { ...credential, secretRef: "../sample" },
  400,
);
console.log(
  "Mounted credential metadata, fail-closed removal and rotation passed",
);
await request("/v3/api-docs", undefined, 404);
const g = (await request("/api/v1/templates"))[0];
await request("/api/v1/workflows/import", g, 400);
g.nodes[1].config.url = "https://not-approved.invalid/example";
await request("/api/v1/workflows/import", g, 400);
g.nodes = g.nodes.slice(0, 1);
g.edges = [];
const workflow =
  "/api/v1/workflows/" + (await request("/api/v1/workflows/import", g)).id;
await request(workflow + "/publish", {});
const run = await request(workflow + "/execute", {}, 202);
let state;
for (let i = 0; i < 100; i++) {
  const result = await request("/api/v1/executions/" + run.id);
  state = result.status;
  if (state === "SUCCEEDED") break;
  await new Promise((resolve) => setTimeout(resolve, 120));
}
assert.equal(state, "SUCCEEDED");
await request("/api/v1/auth/logout", {}, 403, { "X-Forge": "0" });
await request("/api/v1/auth/logout", {});
console.log(
  "Trusted local TLS, Secure cookies, CSRF, hidden docs and denied demo/unapproved destinations passed",
);
