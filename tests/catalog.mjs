import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";
assert.equal(process.env.FORGE_TEST_LAB, "1");
let cookie = "";
async function call(path, body) {
  const response = await fetch("http://127.0.0.1:18098/api/v1/" + path, {
    method: body ? "POST" : "GET",
    headers: { "X-Forge": "1", "Content-Type": "application/json", cookie },
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(30000),
  });
  if (!cookie)
    cookie = response.headers
      .getSetCookie()
      .map((s) => s.split(";")[0])
      .join("; ");
  const raw = await response.text();
  assert.ok(
    response.ok,
    path + " " + response.status + " " + raw.slice(0, 200),
  );
  return JSON.parse(raw);
}
await call("auth/register", {
  email: randomUUID() + "@example.test",
  password: randomUUID(),
});
let total = 0,
  passed = 0;
for (let page = 0; ; page++) {
  const catalog = await call("patterns?mode=CONNECTED&page=" + page);
  assert.equal(catalog.matches, catalog.connected);
  if (!catalog.items.length) break;
  for (const pattern of catalog.items) {
    total++;
    try {
      const { draft } = await call("patterns/" + pattern.id + "/preview");
      assert.equal(draft.nodes.length, pattern.steps.length);
      const wf = await call("workflows", draft);
      const trigger = {
        date: "2026-02-17",
        text: "red,blue",
        number: 1.25,
        items: [1, 1, 2],
        value: true,
        email: "sample@example.test",
      };
      const mocks = Object.fromEntries(
        draft.nodes.map((n) => [n.id, { simulated: true }]),
      );
      const run = await call("workflows/" + wf.id + "/simulate", {
        trigger,
        mocks,
      });
      let result;
      for (let i = 0; i < 120; i++) {
        await sleep(250);
        result = await call("executions/" + run.id);
        if (["FAILED", "SUCCEEDED", "NEEDS_REVIEW"].includes(result.status))
          break;
      }
      assert.equal(result.status, "SUCCEEDED");
      passed++;
    } catch (err) {
      console.error(pattern.id, pattern.steps, err.message);
    }
  }
  console.log("Simulations", passed, "of", total);
}
assert.ok(total > 0);
assert.equal(passed, total);

// Exercise a new adaptation through the real queue, without mocks or services.
const choices = await call(
  "patterns?mode=PARTIAL&q=WorkflowBench+choosefromlist+count",
);
const match = choices.items.find(
  (p) =>
    p.actions.includes("LIST_ITEM") &&
    p.actions.includes("COUNT_ITEMS") &&
    p.actions.every((t) =>
      [
        "MANUAL_TRIGGER",
        "LIST_ITEM",
        "COUNT_ITEMS",
        "JSON_MAPPER",
        "TEXT_FORMATTER",
      ].includes(t),
    ),
);
assert.ok(match, "Missing local selection workflow");
const { draft } = await call("patterns/" + match.id + "/preview");
const wf = await call("workflows", draft);
const path = "workflows/" + wf.id;
await call(path + "/publish", {});
for (const [items, index] of [
  [["bus", "ferry", "train"], 1],
  [["one", "two", "three", "four"], 3],
]) {
  const run = await call(path + "/execute", { trigger: { items, index } });
  let result;
  for (let i = 0; i < 120; i++) {
    await sleep(250);
    result = await call("executions/" + run.id);
    if (["SUCCEEDED", "FAILED", "NEEDS_REVIEW"].includes(result.status)) break;
  }
  assert.equal(result.status, "SUCCEEDED");
  const output = result.nodes.find((n) => n.node === "results").output;
  assert.equal(output.count, items.length);
  assert.equal(output.selected, items[index]);
  console.log("Verified worker result", output.selected, output.count);
}
