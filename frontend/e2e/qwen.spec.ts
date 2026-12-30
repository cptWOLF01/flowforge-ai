import { test, expect } from "@playwright/test";
declare const process: { env: Record<string, string | undefined> };
test("Local Qwen creates a fresh workflow and carries the sample into simulation", async ({
  page,
}) => {
  test.skip(
    process.env.FORGE_LOCAL_AI_TEST !== "1",
    "Requires local llama.cpp",
  );
  test.setTimeout(150000);
  const registration = await page.request.post("/api/v1/auth/register", {
    headers: { "X-Forge": "1" },
    data: {
      email: crypto.randomUUID() + "@example.test",
      password: crypto.randomUUID(),
    },
  });
  expect(registration.ok()).toBeTruthy();
  await page.goto("/dashboard");
  await page.getByRole("button", { name: "Generate", exact: true }).click();
  await expect(page.getByLabel("Provider")).toHaveValue("qwen");
  await page
    .getByLabel("Describe the automation")
    .fill(
      "On manual start turn the input field airport into uppercase and rename it terminal. Return only this single field as JSON.",
    );
  const response = page.waitForResponse(
    (r) => r.url().endsWith("/ai/generate"),
    { timeout: 115000 },
  );
  await page.getByText("Generate preview").click();
  const res = await response,
    body = await res.json();
  expect(res.ok(), body.detail).toBeTruthy();
  expect(body.provider).toBe("qwen");
  expect(body.sample.airport).toBeTruthy();
  await expect(page.locator(".mapTitle")).toContainText("QWEN3");
  await page.screenshot({ path: "test-results/qwen.png" });
  await page
    .getByLabel("Refine this draft")
    .fill("Run every weekday at 9 am IST");
  await page.getByText("Apply change").click();
  await expect(page.locator(".blueprint .block").first()).toContainText(
    "Asia/Kolkata",
  );
  await page.getByText("Undo change").click();
  await expect(page.locator(".blueprint .block").first()).toContainText(
    "Manual Trigger",
  );
  await page.getByText("Use draft").click();
  await page.getByRole("button", { name: "Test", exact: true }).click();
  const input = page.locator(".testBench textarea");
  expect(JSON.parse(await input.inputValue()).trigger).toEqual(body.sample);
  await input.fill(JSON.stringify({ trigger: { airport: "blr" }, mocks: {} }));
  await page.getByText("Start simulation").click();
  await expect(page.locator(".runflag")).toContainText("Succeeded", {
    timeout: 15000,
  });
  await page.locator(".testBench .testStep").last().click();
  await expect(page.locator(".resultDetail pre").last()).toContainText(
    '"terminal": "BLR"',
  );
});
