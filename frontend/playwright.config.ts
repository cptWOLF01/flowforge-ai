declare const process: { env: Record<string, string | undefined> };
import { defineConfig } from "@playwright/test";
export default defineConfig({
  testDir: "./e2e",
  timeout: 60000,
  use: {
    baseURL:
      process.env.FORGE_TEST_LAB === "1"
        ? "http://127.0.0.1:18098"
        : "http://127.0.0.1:8098",
    viewport: { width: 1450, height: 900 },
    screenshot: "only-on-failure",
  },
});
