import { test, expect } from "@playwright/test";
test("Review a local payment draft and simulate both email routes", async ({
  page,
}) => {
  const res = await page.request.post("/api/v1/auth/register", {
    headers: { "X-Forge": "1" },
    data: {
      email: crypto.randomUUID() + "@example.test",
      password: crypto.randomUUID(),
    },
  });
  expect(res.ok()).toBeTruthy();
  await page.goto("/dashboard");
  await page.getByRole("button", { name: "Generate", exact: true }).click();
  await page.getByLabel("Provider").selectOption("");
  await page
    .getByLabel("Describe the automation")
    .fill(
      "Create a payment portal that emails customers based on the payment status",
    );
  await page.getByText("Generate preview").click();
  await expect(page.locator(".blueprint .lane")).toHaveCount(5);
  await expect(page.locator(".blueprint .packet")).toHaveCount(6);
  await page.getByRole("button", { name: "Edit prompt" }).click();
  await expect(page.getByLabel("Describe the automation")).toHaveValue(
    /payment portal/,
  );
  await page.getByText("Generate preview").click();
  await expect(
    page.locator(".blueprint .react-flow__node").last(),
  ).toBeVisible();
  await page.screenshot({ path: "test-results/preview.png" });
  await page.getByText("Use draft").click();
  await page.getByTitle("Switch theme").click();
  await page.getByRole("button", { name: "Test", exact: true }).click();
  const bench = page.locator(".testBench");
  await expect(bench).toBeVisible();
  expect((await bench.boundingBox())!.x).toBeGreaterThan(900);
  const raw = bench.locator("textarea");
  const sample = await raw.inputValue();
  await expect(bench.getByText("Start simulation")).toBeVisible();
  const lastNode = page.locator('.canvas .react-flow__node[data-id="pending"]');
  await expect
    .poll(async () => {
      const box = await lastNode.boundingBox();
      return box && box.x + box.width < (await bench.boundingBox())!.x;
    })
    .toBe(true);
  await page.screenshot({ path: "test-results/testing.png" });
  await raw.fill("{");
  await bench.getByText("Start simulation").click();
  await expect(page.getByRole("status")).toContainText("Correct invalid JSON");
  await bench.getByText("Load example").click();
  await bench.getByText("Start simulation").click();
  const receipt = bench.locator(".testStep").filter({ hasText: "receipt" });
  const decline = bench.locator(".testStep").filter({ hasText: "decline" });
  await expect(receipt).toContainText("Succeeded");
  await expect(decline).toContainText("Skipped");
  await raw.fill(sample.replace('"paid"', '"failed"'));
  await bench.getByText("Start simulation").click();
  await expect(decline).toContainText("Succeeded");
  await expect(receipt).toContainText("Skipped");
  await bench.getByText("Replay flow").click();
  await expect(page.locator(".canvas .packet")).toHaveCount(4);
  await expect(
    page.locator('.react-flow__edge[data-id="e3"] .packet'),
  ).toHaveCount(0);
  await decline.click();
  await expect(bench.locator("pre").last()).toContainText("simulated");
  await expect(page.getByRole("status")).toHaveCount(0, { timeout: 8000 });
  await page.screenshot({ path: "test-results/flow.png" });
  await bench.getByLabel("Close test panel").click();
  await page.getByRole("button", { name: "Test node", exact: true }).click();
  await bench.getByText("Simulate step").click();
  await expect(bench.locator("pre")).toContainText("simulated");
});
