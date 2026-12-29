import assert from "node:assert/strict";
import { createHmac, randomUUID } from "node:crypto";
const base =
  process.env.FORGE_TEST_LAB === "1"
    ? "http://127.0.0.1:18098/api/v1/"
    : "http://127.0.0.1:8098/api/v1/";
async function session() {
  const response = await fetch(base + "auth/register", {
    method: "POST",
    headers: { "X-Forge": "1", "Content-Type": "application/json" },
    body: JSON.stringify({
      email: randomUUID() + "@example.org",
      password: randomUUID(),
    }),
  });
  assert.equal(response.status, 200);
  const Cookie = response.headers
    .getSetCookie()
    .map((c) => c.split(";")[0])
    .join("; ");
  return async (path, body, expected = 200, extra = {}) => {
    const res = await fetch(base + path, {
      headers: {
        Cookie,
        "X-Forge": "1",
        "Content-Type": "application/json",
        ...extra,
      },
      method: body === undefined ? "GET" : "POST",
      body: JSON.stringify(body),
    });
    const raw = await res.text();
    assert.equal(res.status, expected, path + " " + raw.slice(0, 350));
    return raw ? JSON.parse(raw) : null;
  };
}
const api = await session(),
  other = await session();
const templates = await api("templates");
const secret = randomUUID();
const credential = await api("credentials", {
  name: "local",
  destination: "webhook-trigger",
  secret,
});
const wait = async (id, state = "SUCCEEDED") => {
  for (let i = 0; i < 100; i++) {
    const r = await api("executions/" + id);
    if (r.status === state) return r;
    if (["FAILED", "NEEDS_REVIEW", "CANCELLED"].includes(r.status))
      throw Error(JSON.stringify(r.nodes));
    await new Promise((r) => setTimeout(r, 250));
  }
  throw Error("Run timeout " + id);
};
for (const [i, g] of templates.entries()) {
  const hook = g.nodes[0].type === "WEBHOOK_TRIGGER";
  if (hook) g.nodes[0].config.credentialId = credential.id;
  const path = "workflows/" + (await api("workflows", g)).id;
  await api(path + "/publish", {});
  const trigger = {
    email: randomUUID() + "@example.org",
    action: "opened",
    ...(g.name === "Ticket cancellation"
      ? { ticketId: "DEMO-1001", confirm: true }
      : {}),
    ...(g.name === "File metadata validation"
      ? { fileName: "sample.csv", sizeBytes: 5000000 }
      : {}),
    ...(g.name === "Payment status notifications"
      ? { amount: 49, orderId: "TEST-100", status: "paid" }
      : {}),
  };
  let run;
  if (hook) {
    await api(path + "/activate", {});
    const endpoint = (await api("webhooks")).find((h) =>
      path.endsWith(h.workflow),
    );
    const timestamp = Math.floor(Date.now() / 1000),
      delivery = randomUUID();
    const signature = createHmac("sha256", secret)
      .update(timestamp + "." + delivery + "." + JSON.stringify(trigger))
      .digest("hex");
    const send = () =>
      api("hooks/" + endpoint.id, trigger, 202, {
        "X-Delivery": delivery,
        "X-Timestamp": String(timestamp),
        "X-Signature": signature,
      });
    const pair = await Promise.all([send(), send()]);
    assert.equal(pair[0].id, pair[1].id);
    run = pair[0];
  } else run = await api(path + "/execute", { trigger }, 202);
  const r = await wait(run.id);
  if (g.name === "File metadata validation") {
    assert.equal(r.nodes.find((n) => n.node === "accepted").status, "SUCCEEDED");
    const large = await api(
      path + "/execute",
      { trigger: { ...trigger, sizeBytes: 5000001 } },
      202,
    );
    const result = await wait(large.id);
    assert.equal(result.nodes.find((n) => n.node === "oversize").status, "SUCCEEDED");
  }
  if (g.name === "Ticket cancellation") {
    assert.equal(r.nodes.find((n) => n.node === "receipt").status, "SUCCEEDED");
    for (const [ticketId, confirm, expected] of [
      ["DEMO-1002", true, "review"],
      ["DEMO-1001", false, "unchanged"],
    ]) {
      const next = await api(
        path + "/execute",
        { trigger: { ticketId, confirm } },
        202,
      );
      const result = await wait(next.id);
      assert.equal(
        result.nodes.find((n) => n.node === expected).status,
        "SUCCEEDED",
      );
      if (!confirm)
        assert.equal(
          result.nodes.find((n) => n.node === "cancelTicket").status,
          "SKIPPED",
        );
    }
  }
  assert.equal(r.nodes.length, g.nodes.length);
  await other("executions/" + run.id, undefined, 404);
  console.log(
    g.name,
    r.status,
    r.nodes.map((n) => n.attempts),
  );
  if (!i) {
    const sim = await api(path + "/simulate", { trigger }, 202);
    await wait(sim.id, "FAILED");
    const ok = await api(
      path + "/simulate",
      { trigger, mocks: { n1: { statusCode: 200, body: { items: [] } } } },
      202,
    );
    await wait(ok.id);
    await api(path + "/versions/1/restore", {});
    assert.equal((await api("executions/" + run.id)).version, 1);
  }
}
const control = structuredClone(templates[0]);
control.nodes[1] = {
  ...control.nodes[1],
  type: "DELAY",
  config: { seconds: 2 },
};
control.nodes = control.nodes.slice(0, 3);
control.nodes[2].config = { fields: { result: "done" } };
control.edges = control.edges.slice(0, 2);
const path = "workflows/" + (await api("workflows/import", control)).id;
await api(path + "/publish", {});
const run = await api(path + "/execute", {}, 202, { "Idempotency-Key": "one" });
assert.equal(
  run.id,
  (await api(path + "/execute", {}, 202, { "Idempotency-Key": "one" })).id,
);
const item = "executions/" + run.id;
await wait(run.id, "WAITING");
await api(item + "/pause", {});
await new Promise((r) => setTimeout(r, 2500));
assert.equal((await api(item)).status, "PAUSED");
await api(item + "/resume", {});
await wait(run.id);
const next = await api(item + "/restart", {});
await api("executions/" + next.id + "/cancel", {});
await wait(next.id, "CANCELLED");
await api("executions/" + next.id + "/resume", {}, 400);
control.nodes[2].config.fields.result = "{{unknown.email}}";
await api("workflows/import", control, 400);
const ai = await api("ai/generate", { prompt: "Parallel workflow" });
assert.equal(ai.draft.name, "Parallel report");
const localDraft = async (prompt) => {
  const response = await api("ai/generate", { prompt });
  assert.equal(response.local, true);
  return response.draft.nodes;
};
const daily = await localDraft("Daily API report by email");
assert.equal(daily[0].type, "SCHEDULED_TRIGGER");
assert.equal(daily.at(-1).type, "SMTP_EMAIL");
assert.deepEqual(
  (await localDraft("Webhook to Slack and Discord")).map((n) => n.type),
  ["WEBHOOK_TRIGGER", "SLACK_WEBHOOK", "DISCORD_WEBHOOK"],
);
assert.equal(
  (await localDraft("Job alerts in Mumbai"))[2].config.right,
  "Mumbai",
);
assert.equal((await localDraft("Job alerts"))[2].config.right, "Pune");
await api("ai/generate", { prompt: "An unsupported idea" }, 400);
console.log(
  "Pause, resume, restart, cancellation, idempotency, import checks and local drafting passed",
);
console.log(await api("dashboard"));
