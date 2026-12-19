import AxeBuilder from "@axe-core/playwright";
import { expect, test } from "@playwright/test";

const MOCK_API = process.env.MOCK_API_URL ?? "http://localhost:8090";
const PENDING_WITHDRAWAL_ID = "7b0e3c52-4a1d-4c8e-9f21-6d5a1b2c3d4e";

/** Switches the mock's single account; an email containing "admin" gets the admin roles. */
async function useAccount(email) {
  const response = await fetch(`${MOCK_API}/api/v1/auth/login`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ email, password: "e2e-password" })
  });
  expect(response.ok, `mock login as ${email}`).toBe(true);
}

/** The mock API accepts any bearer token that starts with "mock-". */
async function signIn(page) {
  await page.addInitScript(() => {
    window.localStorage.setItem("helium-auth-tokens", JSON.stringify({ accessToken: "mock-access-e2e", refreshToken: "mock-refresh-e2e" }));
  });
}

/** Fails on serious or critical WCAG 2.1 A/AA problems. */
async function expectAccessible(page) {
  const results = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21a", "wcag21aa"]).exclude("nextjs-portal").analyze();
  const serious = results.violations.filter((violation) => violation.impact === "serious" || violation.impact === "critical");
  expect(
    serious.map((violation) => `${violation.id} (${violation.nodes.length}): ${violation.help} → ${violation.nodes[0]?.target.join(" ")}`),
    "accessibility violations"
  ).toEqual([]);
}

async function expectNoHorizontalScroll(page) {
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
  expect(overflow, "page is wider than the screen").toBeLessThanOrEqual(1);
}

// Tests run one at a time (see playwright.config.mjs), so one list is enough.
let consoleErrors = [];

test.beforeEach(async ({ page }) => {
  consoleErrors = [];
  page.on("console", (message) => {
    // The browser logs every non-2xx response; the tests check how the page handles those, so only script errors count here.
    if (message.type() === "error" && !message.text().startsWith("Failed to load resource")) consoleErrors.push(message.text());
  });
  page.on("pageerror", (error) => consoleErrors.push(error.message));
});

test.afterEach(async () => {
  expect(consoleErrors, "console errors").toEqual([]);
});

const PUBLIC_PAGES = [
  ["home", "/"],
  ["log in", "/login"],
  ["sign up", "/signup"],
  ["password reset", "/password-reset"]
];

const SIGNED_IN_PAGES = [
  ["dashboard", "/dashboard"],
  ["markets", "/markets"],
  ["trade", "/trade?symbol=BTCUSDT"],
  ["convert", "/convert"],
  ["wallet", "/wallet"],
  ["deposit", "/wallet/deposit"],
  ["withdraw", "/wallet/withdraw"],
  ["withdrawal confirmation", `/wallet/withdraw/confirm?withdrawalId=${PENDING_WITHDRAWAL_ID}&token=e2e`],
  ["open orders", "/orders/open"],
  ["trade history", "/trades/history"],
  ["settings", "/settings"],
  ["security settings", "/settings?tab=security"],
  ["preferences", "/settings?tab=preferences"],
  ["price alerts", "/settings?tab=alerts"],
  ["API keys", "/settings?tab=api-keys"]
];

test.describe("public pages", () => {
  for (const [name, path] of PUBLIC_PAGES) {
    test(`${name} loads and is accessible @mobile`, async ({ page }) => {
      await page.goto(path);
      await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
      await expectNoHorizontalScroll(page);
      await expectAccessible(page);
    });
  }

  test("signed-out visitors are asked to log in and come back afterwards", async ({ page }) => {
    await page.goto("/wallet");
    await expect(page.getByText("Log in to continue")).toBeVisible();
    await expect(page.getByRole("link", { name: "Log in", exact: true })).toHaveAttribute("href", "/login?next=%2Fwallet");
  });
});

test.describe("signed-in pages", () => {
  test.beforeAll(async () => useAccount("trader@example.com"));
  test.beforeEach(async ({ page }) => signIn(page));

  for (const [name, path] of SIGNED_IN_PAGES) {
    test(`${name} loads and is accessible @mobile`, async ({ page }) => {
      await page.goto(path);
      await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
      await expect(page.getByRole("main")).not.toContainText("didn't load");
      await expectNoHorizontalScroll(page);
      await expectAccessible(page);
    });
  }

  test("home hides create account and log in options when signed in @mobile", async ({ page }) => {
    await page.goto("/");
    await expect(page.getByRole("link", { name: "Go to overview" }).first()).toBeVisible();
    await expect(page.getByRole("link", { name: /create account/i })).toHaveCount(0);
    await expect(page.getByRole("link", { name: /^log in$/i })).toHaveCount(0);
    await expectAccessible(page);
  });

  test("signed-in visitors are redirected away from signup and login", async ({ page }) => {
    await page.goto("/signup");
    await expect(page).toHaveURL(/\/dashboard$/);
    await expect(page.getByText("Estimated portfolio value")).toBeVisible();

    await page.goto("/login?next=%2Fwallet");
    await expect(page).toHaveURL(/\/wallet$/);
  });
});

test.describe("flows", () => {
  test.beforeAll(async () => useAccount("trader@example.com"));
  test.beforeEach(async ({ page }) => signIn(page));

  test("convert USDT to BTC", async ({ page }) => {
    await page.goto("/convert");
    await page.getByLabel("From", { exact: true }).fill("100");
    const convert = page.getByRole("button", { name: "Convert USDT to BTC" });
    await expect(convert).toBeEnabled();
    await convert.click();
    const dialog = page.getByRole("dialog", { name: "Convert USDT to BTC?" });
    await expect(dialog).toContainText("You get about");
    await dialog.getByRole("button", { name: "Confirm" }).click();
    await expect(page.getByText("Converted USDT to BTC")).toBeVisible();
    await expect(page.getByText("USDT → BTC").first()).toBeVisible();
  });

  test("preferences save automatically", async ({ page }) => {
    await page.goto("/settings?tab=preferences");
    const group = page.getByRole("radiogroup", { name: "Default order type" });
    // Pick whichever option isn't selected, so the test works on a mock that already has a saved preference.
    const choice = (await group.getByRole("radio", { name: "Market" }).getAttribute("aria-checked")) === "true" ? "Limit" : "Market";
    await group.getByRole("radio", { name: choice }).click();
    await expect(page.getByText("Saving…")).toBeVisible();
    await expect(page.getByText("Changes save automatically.")).toBeVisible();
    await page.reload();
    await expect(page.getByRole("radiogroup", { name: "Default order type" }).getByRole("radio", { name: choice })).toBeChecked();
  });

  test("confirm a withdrawal from the emailed link", async ({ page }) => {
    await page.goto(`/wallet/withdraw/confirm?withdrawalId=${PENDING_WITHDRAWAL_ID}&token=e2e`);
    await expect(page.getByText("750 USDT")).toBeVisible();
    await page.getByRole("button", { name: "Yes, this was me" }).click();
    // The sample account has two-step verification off, so step 2 asks to turn it on.
    await expect(page.getByText("Turn on two-step verification first")).toBeVisible();
    await expect(page.getByRole("link", { name: "Security settings" })).toHaveAttribute("href", "/settings?tab=security");
  });

  test("an expired withdrawal link explains what to do", async ({ page }) => {
    await page.goto(`/wallet/withdraw/confirm?withdrawalId=${PENDING_WITHDRAWAL_ID}&token=expired`);
    await page.getByRole("button", { name: "Yes, this was me" }).click();
    await expect(page.getByText("This confirmation link has expired")).toBeVisible();
  });
});

test.describe("admin", () => {
  test.beforeAll(async () => useAccount("admin@example.com"));
  test.afterAll(async () => useAccount("trader@example.com"));
  test.beforeEach(async ({ page }) => signIn(page));

  test("admin pages load and are accessible", async ({ page }) => {
    for (const path of ["/admin", "/admin/reconciliation"]) {
      await page.goto(path);
      await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
      await expectAccessible(page);
    }
  });

  test("rejecting a withdrawal needs a reason", async ({ page }) => {
    await page.goto("/admin");
    const rows = page.getByRole("table", { name: "Withdrawals waiting for review" }).getByRole("row");
    const before = await rows.count();
    await page.getByRole("button", { name: "Reject", exact: true }).first().click();
    const dialog = page.getByRole("dialog", { name: "Reject this withdrawal?" });
    await dialog.getByRole("button", { name: "Reject withdrawal" }).click();
    await expect(dialog.getByText("Explain the decision in a few words.")).toBeVisible();
    await dialog.getByLabel("Reason", { exact: true }).fill("Destination failed screening");
    await dialog.getByRole("button", { name: "Reject withdrawal" }).click();
    await expect(page.getByText("Withdrawal rejected")).toBeVisible();
    // rows includes the header row; rejecting the last request replaces the table with an empty state.
    if (before > 2) await expect(rows).toHaveCount(before - 1);
    else await expect(page.getByText("Nothing to review")).toBeVisible();
  });
});

/* ---- price chart ---------------------------------------------------------- */

const rangeWidth = ([from, to]) => to - from;

/** The bars the chart shows, as [first, last] logical indexes. */
async function visibleRange(plot) {
  const value = await plot.getAttribute("data-visible-range");
  return value.split(",").map(Number);
}

/** Zooms in with the mouse wheel, waits over a minute of live updates, and checks the zoom held. */
async function expectZoomKept(page) {
  const chart = page.locator("[data-last-close]");
  await chart.scrollIntoViewIfNeeded();
  const plot = chart.locator("[data-visible-range]");
  await expect(plot).toHaveAttribute("data-visible-range", /,/);
  const initial = rangeWidth(await visibleRange(plot));

  const box = await chart.boundingBox();
  await page.mouse.move(box.x + box.width * 0.4, box.y + box.height * 0.45);
  // The chart caps each wheel step, so scroll a few times like a person would.
  for (let step = 0; step < 6; step += 1) {
    await page.mouse.wheel(0, -300);
    await page.waitForTimeout(100);
  }
  await expect.poll(async () => rangeWidth(await visibleRange(plot))).toBeLessThan(initial * 0.8);
  await page.mouse.move(1, 1);
  const zoomed = rangeWidth(await visibleRange(plot));
  const firstClose = await chart.getAttribute("data-last-close");

  // Long enough for the 60-second candle refetch and at least one new 1-minute bar.
  await page.waitForTimeout(65_000);
  expect(await page.evaluate(() => document.visibilityState)).toBe("visible");
  expect(await chart.getAttribute("data-last-close"), "the chart kept updating").not.toBe(firstClose);
  expect(rangeWidth(await visibleRange(plot)), "zoom after a minute of live updates").toBeCloseTo(zoomed, 0);
}

test.describe("price chart", () => {
  test("credits TradingView beside the homepage chart, not on it", async ({ page }) => {
    await page.goto("/");
    await expect(page.locator("[data-last-close]")).toBeVisible();
    await expect(page.locator("#tv-attr-logo")).toHaveCount(0);
    await expect(page.getByRole("link", { name: /Charts by TradingView/ })).toHaveAttribute("href", "https://www.tradingview.com/");
  });

  test("the trade chart's newest bar follows the live price", async ({ page }) => {
    await signIn(page);
    await page.goto("/trade?symbol=BTCUSDT");
    const chart = page.locator("[data-last-close]");
    await expect(chart).toBeVisible();
    await expect(page.locator("#tv-attr-logo")).toHaveCount(0);
    await expect(page.getByRole("link", { name: /Charts by TradingView/ })).toBeVisible();

    const first = await chart.getAttribute("data-last-close");
    await expect.poll(() => chart.getAttribute("data-last-close"), { timeout: 15_000 }).not.toBe(first);
    const headerPrice = page.locator("span.num.text-lg").first();
    await expect
      .poll(
        async () => {
          const [close, shown] = await Promise.all([chart.getAttribute("data-last-close"), headerPrice.textContent()]);
          return Math.abs(Number(close) - Number((shown ?? "").replace(/[^0-9.]/g, "")));
        },
        { message: "chart close matches the header price", timeout: 15_000 }
      )
      .toBeLessThan(0.01);
  });

  test("zoom survives live updates on the trade chart", async ({ page }) => {
    test.setTimeout(150_000);
    await signIn(page);
    await page.goto("/trade?symbol=BTCUSDT");
    await page.getByRole("radio", { name: "15m" }).click();
    await expectZoomKept(page);
  });

  test("zoom survives live updates on the homepage chart", async ({ page }) => {
    test.setTimeout(150_000);
    await page.goto("/");
    await expectZoomKept(page);
  });
});
