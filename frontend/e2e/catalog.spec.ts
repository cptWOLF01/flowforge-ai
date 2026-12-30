import { test, expect } from "@playwright/test";
test("Preview a connected workflow and simulate an indexed WorkflowBench starter without generation", async ({
  page,
}) => {
  test.setTimeout(100000);
  const headers = { "X-Forge": "1" };
  const r = await page.request.post("/api/v1/auth/register", {
    headers,
    data: {
      email: crypto.randomUUID() + "@example.test",
      password: crypto.randomUUID(),
    },
  });
  expect(r.ok()).toBeTruthy();
  const draft = await page.request.post("/api/v1/ai/generate", {
    headers,
    data: { prompt: "automation of ticket canclation" },
  });
  expect((await draft.json()).draft.name).toBe("Ticket cancellation");
  await page.goto("/templates");
  const library = page.locator(".library");
  const search = library.getByLabel("Find a pattern");
  const mode = library.getByLabel("Conversion type");
  await page.getByLabel("Search ready-made templates").fill("manual API Slack");
  await page.getByText("Search full library").click();
  await expect(search).toHaveValue("manual API Slack");
  await mode.selectOption("CONNECTED");
  await expect(library.locator("summary").first()).toContainText(
    "Connected draft",
    { timeout: 15000 },
  );
  await library.locator("summary").first().click();
  await library.getByText("Preview connected draft").first().click();
  await expect(page.locator(".blueprint .mapTitle")).toContainText(/slack/i);
  await page.getByRole("button", { name: "Close", exact: true }).click();
  await search.fill("WorkflowBench text split count");
  await mode.selectOption("PARTIAL");
  await expect(library.locator("summary").first()).toContainText(
    "WorkflowBench",
  );
  await library.locator("summary").first().click();
  await library.getByText("Preview partial starter").first().click();
  await expect(page.locator(".blueprint .mapTitle")).toContainText(
    /split text/i,
  );
  await expect(page.locator(".blueprint .mapTitle")).toContainText(
    "1 suggested data link.",
  );
  await expect(
    page.locator(".blueprint .wireLabel").filter({ hasText: "items" }).first(),
  ).toBeVisible();
  await page.screenshot({ path: "test-results/catalog-preview.png" });
  await page.getByText("Use draft").click();
  await page.getByRole("button", { name: "Test", exact: true }).click();
  await page.getByText("Start simulation").click();
  await expect(page.locator(".runflag")).toContainText("Succeeded", {
    timeout: 15000,
  });
  await page
    .locator(".testBench .testStep")
    .filter({ hasText: "step1" })
    .click();
  await expect(page.locator(".resultDetail pre").last()).toContainText("green");
  await page
    .locator(".testBench .testStep")
    .filter({ hasText: "step2" })
    .click();
  await expect(page.locator(".resultDetail pre").last()).toContainText(
    '"count": 3',
  );
  await page.goto("/templates");
  await search.fill("WorkflowBench choosefromlist count");
  await mode.selectOption("PARTIAL");
  const entry = library
    .locator("details")
    .filter({ hasText: "Preview local adaptation" })
    .first();
  await entry.locator("summary").click();
  await entry.getByText("Preview local adaptation").click();
  await expect(page.locator(".blueprint .mapTitle")).toContainText(
    "Local adaptation",
  );
  await expect(
    page.locator(".blueprint .block").filter({ hasText: "Select item" }),
  ).toBeVisible();
  await expect(
    page.locator(".blueprint .block").filter({ hasText: "Collect results" }),
  ).toBeVisible();
  await page.screenshot({ path: "test-results/selection-preview.png" });
  await page.getByText("Use draft").click();
  await page.getByRole("button", { name: "Test", exact: true }).click();
  const sample = page.locator(".testBench textarea");
  const data = JSON.parse(await sample.inputValue());
  data.trigger.items = ["bus", "train", "flight", "ferry"];
  data.trigger.index = 2;
  await sample.fill(JSON.stringify(data));
  await page.getByText("Start simulation").click();
  await expect(page.locator(".runflag")).toContainText("Succeeded", {
    timeout: 15000,
  });
  await page.locator(".testStep").filter({ hasText: "results" }).click();
  await expect(page.locator(".resultDetail pre").last()).toContainText(
    '"selected": "flight"',
  );
  await expect(page.locator(".resultDetail pre").last()).toContainText(
    '"count": 4',
  );
});
