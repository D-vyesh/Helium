/**
 * Browser smoke tests against the web app and the mock API (no Java backend).
 *
 *   npm run test:e2e                 # starts `npm run web:mock` unless it's already running
 *   BROWSER_CHANNEL=chrome npm run test:e2e
 *
 * Locally this uses the installed Microsoft Edge (or BROWSER_CHANNEL). In CI it
 * uses Playwright's own Chromium: `npx playwright install --with-deps chromium`.
 */
import { defineConfig, devices } from "@playwright/test";

const baseURL = process.env.BASE_URL ?? "http://localhost:3100";
const channel = process.env.CI ? undefined : (process.env.BROWSER_CHANNEL ?? "msedge");

export default defineConfig({
  testDir: ".",
  testMatch: /.*\.spec\.mjs$/,
  outputDir: "./test-results",
  // The mock API holds one account in memory, so tests share state: run them in order.
  fullyParallel: false,
  workers: 1,
  forbidOnly: Boolean(process.env.CI),
  retries: process.env.CI ? 1 : 0,
  // The dev server compiles each page on first visit, which can take a while.
  timeout: 120_000,
  expect: { timeout: 20_000 },
  reporter: process.env.CI ? [["github"], ["list"]] : "list",
  use: {
    baseURL,
    channel,
    colorScheme: "dark",
    navigationTimeout: 90_000,
    trace: "retain-on-failure"
  },
  projects: [
    { name: "desktop", use: { ...devices["Desktop Chrome"], channel, viewport: { width: 1440, height: 900 } } },
    { name: "mobile", use: { ...devices["Pixel 7"], channel }, grep: /@mobile/ }
  ],
  webServer: {
    command: "node testing/e2e/dev-with-mock.mjs",
    cwd: "../..",
    url: baseURL,
    reuseExistingServer: !process.env.CI,
    timeout: 240_000,
    stdout: "ignore",
    stderr: "pipe"
  }
});
