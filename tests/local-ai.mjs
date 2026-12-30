import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";
assert.equal(process.env.FORGE_TEST_LAB, "1");
let Cookie = "";
async function call(path, body) {
  const r = await fetch("http://127.0.0.1:18098/api/v1/" + path, {
    method: body ? "POST" : "GET",
    headers: { Cookie, "Content-Type": "application/json", "X-Forge": "1" },
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(118000),
  });
  if (!Cookie)
    Cookie = r.headers
      .getSetCookie()
      .map((s) => s.split(";")[0])
      .join("; ");
  const raw = await r.text();
  assert.ok(r.ok, path + " " + r.status + " " + raw.slice(0, 400));
  return JSON.parse(raw);
}
await call("auth/register", {
  email: randomUUID() + "@example.test",
  password: randomUUID(),
});
assert.equal((await call("ai/local")).ready, true);
const cases = [
  [
    "Split the incoming text on commas, remove duplicates and count the unique items. Start manually.",
    [[{ text: "red,blue,red,green" }, { count: 3 }]],
  ],
  [
    "Manual trigger. Split trigger.text at each comma into items, then count the resulting items. Return just the count.",
    [[{ text: "red,green,blue" }, { count: 3 }]],
  ],
  [
    "On a manual start, turn warehouse code into uppercase and rename it depot. Copy the parcel number into tracking. Return just those two fields as JSON. The source keys are warehouse and parcel.",
    [
      [
        { warehouse: "pNe", parcel: 381 },
        { depot: "PNE", tracking: 381 },
      ],
    ],
  ],
  [
    "Manual trigger. Convert trigger.shipDate from ISO date to dd/MM/yyyy using a date formatter.",
    [[{ shipDate: "2026-02-17" }, { date: "17/02/2026" }]],
  ],
  [
    "Manual trigger. If the numeric field humidity is above 65, output the text Damp, otherwise output the text Dry. Use a separate text formatter on each branch.",
    [
      [{ humidity: 66 }, { text: "Damp" }],
      [{ humidity: 65 }, { text: "Dry" }],
    ],
  ],
];
let failed = 0;
for (const [prompt, inputs] of cases) {
  try {
    const t = Date.now();
    const { draft, provider, sample } = await call("ai/generate", {
      provider: "qwen",
      prompt,
    });
    assert.equal(provider, "qwen");
    console.log(
      "Generated",
      Date.now() - t,
      "ms",
      JSON.stringify(draft.nodes.map((x) => [x.type, x.config])),
      JSON.stringify(sample),
    );
    await verify(draft, inputs);
    if (prompt.includes("warehouse")) {
      const revised = await call("ai/generate", {
        provider,
        prompt,
        draft,
        sample,
        change:
          "Rename the output field depot to hub. Keep uppercase conversion and tracking exactly as they are.",
      });
      await verify(revised.draft, [
        [
          { warehouse: "lOn", parcel: 17 },
          { hub: "LON", tracking: 17 },
        ],
      ]);
    }
    async function verify(draft, inputs) {
      assert.equal(draft.nodes[0].type, "MANUAL_TRIGGER");
      const wf = await call("workflows", draft);
      for (const [trigger, expected] of inputs) {
        const run = await call("workflows/" + wf.id + "/simulate", {
          trigger,
          mocks: {},
        });
        let result;
        for (let i = 0; i < 100; i++) {
          result = await call("executions/" + run.id);
          if (["SUCCEEDED", "FAILED"].includes(result.status)) break;
          await sleep(200);
        }
        assert.equal(result.status, "SUCCEEDED");
        const active = result.nodes.filter((n) => n.status === "SUCCEEDED");
        const last = active.find(
          (n) =>
            !draft.edges.some(
              (e) =>
                e.source === n.node && active.some((a) => a.node === e.target),
            ),
        );
        assert.deepEqual(last.output, expected);
        console.log("Verified", JSON.stringify(last.output));
      }
    }
  } catch (e) {
    failed++;
    console.error(e.message);
  }
}
assert.equal(failed, 0);
