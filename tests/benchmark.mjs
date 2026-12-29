import { randomUUID } from "node:crypto";
import assert from "node:assert/strict";
const base =
  process.env.FORGE_TEST_LAB === "1"
    ? "http://127.0.0.1:18098/api/v1/"
    : "http://127.0.0.1:8098/api/v1/";
let Cookie = "";
async function req(path, body) {
  const res = await fetch(base + path, {
    headers: { Cookie, "Content-Type": "application/json", "X-Forge": "1" },
    method: body ? "POST" : "GET",
    body: JSON.stringify(body),
  });
  if (!res.ok) throw Error(path + " " + res.status);
  if (!Cookie)
    Cookie = res.headers
      .getSetCookie()
      .map((c) => c.split(";")[0])
      .join("; ");
  return res.json();
}
await req("auth/register", {
  email: randomUUID() + "@example.org",
  password: randomUUID(),
});
const g = (await req("templates"))[0];
const path = "workflows/" + (await req("workflows", g)).id;
await req(path + "/publish", {});
const tick = performance.now(),
  accepted = [];
const runs = await Promise.allSettled(
  Array.from({ length: 100 }, async () => {
    const t = performance.now();
    const { id } = await req(path + "/execute", {});
    accepted.push(performance.now() - t);
    return id;
  }),
);
const ids = runs.filter((x) => x.status === "fulfilled").map((x) => x.value);
const results = [];
for (let i = 0; i < 240 && ids.length; i++) {
  await new Promise((r) => setTimeout(r, 500));
  const rows = (
    await Promise.all([req("executions?page=0"), req("executions?page=1")])
  ).flat();
  if (rows.length === ids.length && rows.every((r) => r.finished)) break;
}
const elapsed = (performance.now() - tick) / 1000;
for (let i = 0; i < ids.length; i += 10)
  results.push(
    ...(await Promise.all(
      ids.slice(i, i + 10).map((id) => req("executions/" + id)),
    )),
  );
function summary(nums) {
  nums.sort((a, b) => a - b);
  return [0.5, 0.95, 0.99].map((p) =>
    Number(nums[Math.ceil(nums.length * p) - 1]?.toFixed(2)),
  );
}
const ms = (x) => Date.parse(x);
const complete = results.filter((r) => r.status === "SUCCEEDED");
console.log({
  elapsed,
  throughput: complete.length / elapsed,
  failed: 100 - complete.length,
  accepted: summary(accepted),
  dispatch: summary(
    complete.map((r) => ms(r.nodes[0].started) - ms(r.created)),
  ),
  http: summary(
    complete.map((r) => ms(r.nodes[1].finished) - ms(r.nodes[1].started)),
  ),
  duration: summary(complete.map((r) => ms(r.finished) - ms(r.created))),
});
assert.equal(complete.length, 100);
