import { test, expect } from "@playwright/test";
test("Build a graph by dragging and connecting, publish and restore", async ({
  page,
}) => {
  const email = "canvas-" + Date.now() + "@example.org",
    password = crypto.randomUUID();
  await page.goto("/register");
  await page.getByLabel("Email address").fill(email);
  await page.getByLabel("Password").fill(password);
  await page.getByRole("button", { name: "Create account" }).click();
  await page.getByRole("button", { name: "New workflow" }).click();
  await page.getByRole("dialog").getByLabel("Name").fill("Canvas test");
  await page.getByRole("dialog").getByText("Save").click();
  const canvas = page.locator(".canvas");
  await page
    .getByRole("button", { name: "Log", exact: true })
    .dragTo(canvas, { targetPosition: { x: 890, y: 310 } });
  await expect(page.locator(".react-flow__node")).toHaveCount(2);
  await page.waitForTimeout(500);
  const from = page
    .locator(".react-flow__node")
    .first()
    .locator(".source")
    .first();
  const to = page.locator(".react-flow__node").last().locator(".target");
  const a = await from.boundingBox(),
    b = await to.boundingBox();
  await page.mouse.move(a!.x + a!.width / 2, a!.y + a!.height / 2);
  await page.mouse.down();
  await page.mouse.move(b!.x + b!.width / 2, b!.y + b!.height / 2, {
    steps: 24,
  });
  await page.mouse.up();
  await expect(page.locator(".react-flow__edge")).toHaveCount(1);
  await page.getByRole("button", { name: "Validate" }).click();
  await expect(page.getByRole("status")).toHaveText("Workflow valid");
  page.on("dialog", (dialog) => dialog.accept());
  await page.getByRole("button", { name: "Publish" }).click();
  await page.getByRole("button", { name: "v1", exact: true }).click();
  await page.getByRole("button", { name: "Compare" }).click();
  await expect(page.getByText("No changes since publication")).toBeVisible();
  await page.getByRole("button", { name: "Restore" }).click();
  await expect(
    page.getByRole("button", { name: "v2", exact: true }),
  ).toBeVisible();
  await page.getByTitle("Back to workflows").click();
  await page.getByLabel("Find workflow").fill("missing-unique-search");
  await expect(page.getByText("No matching results")).toBeVisible();
  await page.getByLabel("Find workflow").clear();
  await page.getByLabel("Filter status").selectOption("INACTIVE");
  await page.getByRole("button", { name: "Newest first" }).click();
  await expect(page.getByTitle("Duplicate")).toBeVisible();
  await page.getByTitle("Sign out").click();
  await page.getByLabel("Email address").fill(email);
  await page.getByLabel("Password").fill(password);
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByRole("heading", { name: "Overview" })).toBeVisible();
});
