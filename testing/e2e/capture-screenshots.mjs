/**
 * Captures design-review screenshots of the web app running against the mock
 * API (start it first with `npm run web:mock`).
 *
 *   node testing/e2e/capture-screenshots.mjs [page ...]
 *
 * Pages: see PAGES below (home, login, trade, dashboard, wallet, settings, admin, …).
 * Writes PNGs to testing/e2e/screenshots/ at 1440px (desktop) and 390px (mobile),
 * and prints any console errors the pages log. Uses the installed Microsoft Edge
 * (BROWSER_CHANNEL=chrome to use Chrome instead).
 */
import { chromium } from "@playwright/test";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const outDir = path.join(here, "screenshots");
const baseUrl = process.env.BASE_URL ?? "http://localhost:3100";

const PAGES = {
  home: { path: "/", fullPage: true },
  login: { path: "/login" },
  signup: { path: "/signup" },
  trade: { path: "/trade?symbol=BTCUSDT", auth: true, ready: "canvas" },
  markets: { path: "/markets", auth: true, fullPage: true },
  dashboard: { path: "/dashboard", auth: true, fullPage: true },
  wallet: { path: "/wallet", auth: true, fullPage: true },
  deposit: { path: "/wallet/deposit", auth: true, fullPage: true },
  withdraw: { path: "/wallet/withdraw", auth: true, fullPage: true },
  "withdraw-confirm": { path: "/wallet/withdraw/confirm?withdrawalId=7b0e3c52-4a1d-4c8e-9f21-6d5a1b2c3d4e&token=screenshot", auth: true, fullPage: true },
  convert: { path: "/convert", auth: true, fullPage: true },
  orders: { path: "/orders/open", auth: true, fullPage: true },
  settings: { path: "/settings", auth: true, fullPage: true },
  security: { path: "/settings?tab=security", auth: true, fullPage: true },
  preferences: { path: "/settings?tab=preferences", auth: true, fullPage: true },
  alerts: { path: "/settings?tab=alerts", auth: true, fullPage: true },
  "api-keys": { path: "/settings?tab=api-keys", auth: true, fullPage: true },
  admin: { path: "/admin", auth: true, admin: true, fullPage: true },
  reconciliation: { path: "/admin/reconciliation", auth: true, admin: true, fullPage: true }
};

const VIEWPORTS = {
  desktop: { viewport: { width: 1440, height: 900 }, deviceScaleFactor: 1 },
  mobile: { viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true }
};

const requested = process.argv.slice(2);
const names = requested.length ? requested : ["home", "login", "trade"];
const unknown = names.filter((name) => !PAGES[name]);
if (unknown.length) {
  console.error(`Unknown page: ${unknown.join(", ")}. Choose from ${Object.keys(PAGES).join(", ")}.`);
  process.exit(1);
}

await mkdir(outDir, { recursive: true });
const browser = await chromium.launch({ channel: process.env.BROWSER_CHANNEL ?? "msedge" });
const problems = [];

try {
  for (const [device, options] of Object.entries(VIEWPORTS)) {
    for (const name of names) {
      const page$ = PAGES[name];
      const context = await browser.newContext({ ...options, colorScheme: "dark", reducedMotion: "no-preference" });
      if (page$.auth) {
        // The mock API accepts any bearer token that starts with "mock-".
        await context.addInitScript(() => {
          window.localStorage.setItem("helium-auth-tokens", JSON.stringify({ accessToken: "mock-access-screenshot", refreshToken: "mock-refresh-screenshot" }));
        });
        if (page$.admin) {
          await fetch(`${process.env.MOCK_API_URL ?? "http://localhost:8090"}/api/v1/auth/login`, {
            method: "POST",
            headers: { "content-type": "application/json" },
            body: JSON.stringify({ email: "admin@example.com", password: "screenshot" })
          });
        }
      }
      const page = await context.newPage();
      page.on("console", (message) => {
        if (message.type() === "error") problems.push(`${device} ${name}: ${message.text().slice(0, 300)}`);
      });
      page.on("pageerror", (error) => problems.push(`${device} ${name}: ${error.message.slice(0, 300)}`));
      await page.goto(`${baseUrl}${page$.path}`, { waitUntil: "networkidle", timeout: 120_000 }).catch(() => undefined);
      if (page$.ready) await page.waitForSelector(page$.ready, { timeout: 30_000 }).catch(() => problems.push(`${device} ${name}: never showed ${page$.ready}`));
      await page.waitForTimeout(3000);
      const file = path.join(outDir, `${name}-${device}.png`);
      const fullPage = Boolean(page$.fullPage);
      await page.screenshot({ path: file, fullPage });
      console.log(`Saved ${path.relative(process.cwd(), file)}`);
      await context.close();
    }
  }
} finally {
  await browser.close();
}

if (problems.length) {
  console.log("\nConsole errors:");
  for (const problem of problems) console.log(`- ${problem}`);
} else {
  console.log("\nNo console errors.");
}
