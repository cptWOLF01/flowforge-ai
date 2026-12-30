import { test, expect } from "@playwright/test";
test("Search references and simulate a newly composed branch with an icon map", async ({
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
  await page.goto("/templates");
  const library = page.locator(".library");
  await library.getByLabel("Find a pattern").fill("webhook slack");
  await library.getByRole("button", { name: "Search", exact: true }).click();
  await expect(library.locator("details").first()).toContainText(/Slack/i);
  await library.locator("summary").first().click();
  await library.getByText("Use supported steps").first().click();
  await page.getByLabel("Provider").selectOption("");
  await page.getByText("Generate preview").click();
  await expect(page.locator(".blueprint .guideBody")).toContainText("Slack");
  await page.getByRole("button", { name: "Close", exact: true }).click();
  await library.getByText("Adapt prompt").first().click();
  await page.getByLabel("Provider").selectOption("");
  const prompt = page.getByLabel("Describe the automation");
  await expect(prompt).toHaveValue(/Slack/i);
  await prompt.fill(
    "Webhook, if amount exceeds 100 then Slack and Discord otherwise log",
  );
  await page.getByText("Generate preview").click();
  await expect(page.locator(".blueprint .react-flow__node")).toHaveCount(5);
  await page
    .getByLabel("Refine this draft")
    .fill("Change the threshold to 350");
  await page.getByText("Apply change").click();
  await expect(
    page.locator(".blueprint .block").filter({ hasText: "Condition" }),
  ).toContainText("350");
  await page.getByLabel("Refine this draft").fill("Add Slack");
  await page.getByText("Apply change").click();
  await expect(page.locator(".draftRevision [role=alert]")).toContainText(
    "Which path",
  );
  await page.getByText("Undo change").click();
  await expect(
    page.locator(".blueprint .block").filter({ hasText: "Condition" }),
  ).toContainText("100");
  await page.getByText("Use draft").click();
  await expect(page.locator(".miniIcon svg")).toHaveCount(5);
  await expect(
    page
      .locator(".overviewMap path[stroke]")
      .first()
      .or(page.locator(".overviewMap g[stroke] path").first())
      .first(),
  ).toBeAttached();
  await page.screenshot({ path: "test-results/pattern-map.png" });
  await page.locator(".miniIcon").nth(1).click();
  await expect(page.locator(".inspector h3")).toHaveText("If");
  await page.getByRole("button", { name: "Test", exact: true }).click();
  const panel = page.locator(".testBench");
  await expect(panel.locator("textarea")).toHaveValue(/"amount": 101/);
  await panel.getByText("Start simulation").click();
  await expect(
    panel.locator(".testStep").filter({ hasText: "Succeeded" }),
  ).toHaveCount(4);
  await expect(
    panel.locator(".testStep").filter({ hasText: "Skipped" }),
  ).toHaveCount(1);
});
