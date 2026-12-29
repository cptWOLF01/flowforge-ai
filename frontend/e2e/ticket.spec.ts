import { test, expect } from "@playwright/test";
test("Ticket cancellation search, safe simulation and file pattern fallback", async ({
  page,
}) => {
  const headers = { "X-Forge": "1" };
  const registration = await page.request.post("/api/v1/auth/register", {
    headers,
    data: {
      email: crypto.randomUUID() + "@example.test",
      password: crypto.randomUUID(),
    },
  });
  expect(registration.ok()).toBeTruthy();
  const prompt =
    "Build a File Processing workflow using Schedule Trigger, Read Binary File, Move Binary Data, Function, Execute Command, If, No Op.";
  const result = await page.request.post("/api/v1/ai/generate", {
    headers,
    data: { provider: "qwen", prompt },
  });
  expect(result.status()).toBe(400);
  expect((await result.json()).detail).toContain("File metadata validation");
  await page.goto("/dashboard");
  await page.getByRole("button", { name: "Generate", exact: true }).click();
  await page.getByLabel("Describe the automation").fill(prompt);
  await page.getByText("Preview File metadata validation").click();
  const map = page.locator(".blueprint .mapTitle");
  await expect(map).toContainText("File metadata validation");
  await page.goto("/templates");
  const library = page.locator(".library");
  await library.locator("summary").first().click();
  await library.getByText("Preview file size check").first().click();
  await expect(map).toContainText("File metadata validation");
  await page.getByRole("button", { name: "Close", exact: true }).click();
  const query = "automation of ticket canclation";
  await library.getByLabel("Find a pattern").fill(query);
  await library.getByRole("button", { name: "Search", exact: true }).click();
  await expect(library.getByText("Preview Ticket cancellation")).toBeVisible();
  await page.getByLabel("Search ready-made templates").fill(query);
  const cards = page.locator(".templateCards section");
  await expect(cards).toHaveCount(1);
  await cards.getByText("Preview").click();
  await expect(map).toContainText("Ticket cancellation");
  await page.getByText("Use draft").click();
  await page.getByRole("button", { name: "Test", exact: true }).click();
  const bench = page.locator(".testBench");
  const raw = bench.locator("textarea");
  const sample = JSON.parse(await raw.inputValue());
  expect(sample.trigger.confirm).toBe(true);
  await bench.getByText("Start simulation").click();
  const step = (id: string) =>
    bench.locator(".testStep").filter({ hasText: id });
  await expect(step("receipt")).toContainText("Succeeded");
  sample.trigger.confirm = false;
  await raw.fill(JSON.stringify(sample));
  await bench.getByText("Start simulation").click();
  await expect(step("unchanged")).toContainText("Succeeded");
  await expect(step("cancelTicket")).toContainText("Skipped");
});
