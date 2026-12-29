import { test, expect } from "@playwright/test";
test("Register, edit, publish, run and inspect a workflow", async ({
  page,
}) => {
  page.on("pageerror", (e) => console.error(e.message));
  await page.goto("/");
  await page.screenshot({ path: "test-results/landing.png" });
  await page
    .getByLabel("Email address")
    .fill("play-" + Date.now() + "@example.org");
  await page.getByLabel("Password").fill("play-" + crypto.randomUUID());
  await page.getByRole("button", { name: "Create account" }).click();
  await page.getByRole("link", { name: "Templates", exact: true }).click();
  await page
    .locator("section")
    .filter({ hasText: "API data processing" })
    .getByText("Preview")
    .click();
  await page.getByText("Use draft").click();
  await page.getByLabel("Workflow name").fill("Processing demo");
  await page.locator(".react-flow__node").nth(1).click();
  await expect(page.getByLabel("url")).toHaveValue("http://mock:8080/jobs");
  await page.getByLabel("url").fill("http://mock:8080/jobs");
  await expect(page.getByText("Saved", { exact: true })).toBeVisible();
  await page.screenshot({ path: "test-results/studio.png" });
  page.on("dialog", (d) => d.accept());
  await page.getByRole("button", { name: "Publish", exact: true }).click();
  await page.getByRole("button", { name: "Run", exact: true }).click();
  await page.getByRole("button", { name: "Start run" }).click();
  await expect(page.locator(".runflag")).toContainText("Succeeded", {
    timeout: 15000,
  });
  await page.screenshot({ path: "test-results/run.png" });
  await page.getByText("Inspect run").click();
  await expect(page.locator("h1")).toContainText("Processing demo");
  await page.getByRole("link", { name: "Executions", exact: true }).click();
  await page.getByLabel("Filter status").selectOption("FAILED");
  await expect(page.getByText("No matching results")).toBeVisible();
  await page.getByLabel("Filter status").selectOption("SUCCEEDED");
  await expect(page.getByText("Processing demo")).toBeVisible();
});
