import { chromium } from "../frontend/node_modules/playwright/index.mjs";
import { execFileSync } from "node:child_process";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
assert.equal(process.env.FORGE_TEST_LAB, "1");
const compose = (...args) =>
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
      "--profile",
      "observe",
      "exec",
      "-T",
      ...args,
    ],
    { encoding: "utf8" },
  ).trim();
const prom = (path) =>
  JSON.parse(
    compose("web", "wget", "-qO-", "http://prometheus:9090/api/v1/" + path),
  ).data;
assert.equal(
  prom("rules").groups.find((g) => g.name === "flowforge").rules.length,
  4,
);
const targets = prom("targets").activeTargets;
assert.ok(targets.length >= 2 && targets.every((t) => t.health === "up"));
const dashboard = JSON.parse(
  readFileSync("infrastructure/dashboard.json", "utf8"),
);
const browser = await chromium.launch();
try {
  const page = await browser.newPage({
    viewport: { width: 1360, height: 1350 },
  });
  const base = "http://127.0.0.1:18310";
  await page.route("**/*", (route) =>
    route
      .request()
      .url()
      .startsWith(base + "/")
      ? route.continue()
      : route.abort(),
  );
  const login = await page.request.post(base + "/login", {
    maxRedirects: 0,
    data: {
      user: "admin",
      password: compose("grafana", "cat", "/run/forge/GRAFANA_PASSWORD"),
    },
  });
  assert.equal(login.status(), 200);
  await page.goto(
    base + "/d/flowforge/flow-forge-operations?from=now-15m&to=now&kiosk=true",
  );
  for (const panel of dashboard.panels) {
    await page
      .getByText(panel.title, { exact: true })
      .first()
      .waitFor({ timeout: 30000 });
    const result = prom(
      "query?query=" + encodeURIComponent(panel.targets[0].expr),
    ).result;
    console.log(panel.title, result.length ? "data" : "idle");
    if (!["Open circuits", "Average node time (s)"].includes(panel.title))
      assert.ok(result.length, panel.title);
  }
  await page.waitForTimeout(2500);
  await page.screenshot({ path: ".local/monitoring.png", fullPage: true });
} finally {
  await browser.close();
}
