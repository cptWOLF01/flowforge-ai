import { randomUUID } from "node:crypto";
import assert from "node:assert/strict";
const base =
  process.env.FORGE_TEST_LAB === "1"
    ? "http://127.0.0.1:18098/api/v1/"
    : "http://127.0.0.1:8098/api/v1/";
const user = { email: randomUUID() + "@example.org", password: randomUUID() };
let cookie = "";
async function call(path, body, status = 200, headers = {}) {
  const response = await fetch(base + path, {
    headers: {
      "Content-Type": "application/json",
      "X-Forge": "1",
      Cookie: cookie,
      ...headers,
    },
    method: body ? "POST" : "GET",
    body: JSON.stringify(body),
  });
  assert.equal(response.status, status, path);
  const cookies = response.headers.getSetCookie();
  if (cookies.length) {
    for (const header of cookies)
      assert.match(header, /HttpOnly.*SameSite=Strict/i);
    cookie = cookies.map((h) => h.split(";")[0]).join("; ");
  }
  const raw = await response.text();
  return raw ? JSON.parse(raw) : undefined;
}
await call("auth/register", user);
const initial = cookie;
await call("auth/refresh", {});
assert.notEqual(initial, cookie);
await call("auth/me", undefined, 401, { Cookie: initial });
await call("auth/refresh", {}, 401, { Cookie: initial });
await call("admin/users", undefined, 403);
await call("admin/audit", undefined, 403);
await call("workflows", {}, 403, { "X-Forge": "0" });
const g = (await call("templates"))[0];
const path = "workflows/" + (await call("workflows", g)).id;
await call(path + "/publish", {});
const { id } = await call(path + "/execute", {}, 202);
async function read(last) {
  const controller = new AbortController();
  const response = await fetch(base + "executions/" + id + "/events", {
    headers: { Cookie: cookie, "Last-Event-ID": String(last) },
    signal: AbortSignal.any([controller.signal, AbortSignal.timeout(8000)]),
  });
  assert.equal(response.status, 200);
  const decoder = new TextDecoder();
  let data = "";
  try {
    for await (const chunk of response.body) {
      data += decoder.decode(chunk);
      const ids = [...data.matchAll(/^id:\s*(\d+)/gm)].map((m) => Number(m[1]));
      if (ids.length > 1) {
        assert.ok(ids.every((v, i) => v > (ids[i - 1] || last)));
        return ids[0];
      }
    }
  } finally {
    controller.abort();
  }
  throw Error("No SSE events");
}
const cursor = await read(0);
assert.ok((await read(cursor)) > cursor);
await call("auth/password", {
  current: user.password,
  replacement: randomUUID(),
});
const beforeLogout = cookie;
await call("auth/logout", {}, 200, {
  Cookie: beforeLogout.split("; ").find((c) => c.startsWith("access=")),
});
await call("auth/me", undefined, 401, { Cookie: beforeLogout });
await call("auth/refresh", {}, 401, { Cookie: beforeLogout });
console.log(
  "Rotation, replay rejection, role and request checks, SSE replay, password replacement and logout passed",
);
