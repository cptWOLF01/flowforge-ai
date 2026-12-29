import { test, expect } from "@playwright/test";

test("Schedule and mapping controls persist a valid draft", async ({
  page,
}) => {
  const registration = await page.request.post("/api/v1/auth/register", {
    headers: { "X-Forge": "1" },
    data: {
      email: crypto.randomUUID() + "@example.test",
      password: crypto.randomUUID(),
    },
  });
  expect(registration.ok()).toBeTruthy();
  const created = await page.request.post("/api/v1/workflows", {
    headers: { "X-Forge": "1" },
    data: {
      name: "Scheduled mapping",
      schemaVersion: 1,
      nodes: [
        {
          type: "SCHEDULED_TRIGGER",
          id: "start",
          position: { x: 40, y: 100 },
          config: { cron: "0 0 9 * * ?", zone: "UTC", misfire: "SKIP" },
        },
        {
          type: "JSON_MAPPER",
          id: "output",
          position: { x: 380, y: 100 },
          config: { fields: { result: "{{input}}" } },
        },
      ],
      edges: [{ id: "edge", source: "start", target: "output" }],
    },
  });
  expect(created.ok()).toBeTruthy();
  const { id } = await created.json();
  await page.goto("/editor/" + id);
  await page.locator(".react-flow__node").first().click();
  await page.getByLabel("Daily or weekly time").fill("13:25");
  await page
    .getByRole("combobox", { name: "Day", exact: true })
    .selectOption("FRI");
  await expect(page.getByLabel("cron", { exact: true })).toHaveValue(
    "0 25 13 ? * FRI",
  );
  await page.locator(".react-flow__node").last().click();
  await page.getByLabel("New field name").fill("contact");
  await page.getByRole("button", { name: "Add field" }).click();
  await page.getByLabel("contact", { exact: true }).fill("{{input.email}}");
  await expect
    .poll(async () => {
      const r = await page.request.get("/api/v1/workflows/" + id);
      const { draft } = await r.json();
      return [draft.nodes[0].config.cron, draft.nodes[1].config.fields.contact];
    })
    .toEqual(["0 25 13 ? * FRI", "{{input.email}}"]);
});
