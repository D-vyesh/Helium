import { existsSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";

const appDir = fileURLToPath(new URL("../../app", import.meta.url));

/** Every URL the navigation, emails or docs link to. */
const routes = [
  "/",
  "/login",
  "/signup",
  "/register",
  "/password-reset",
  "/reset-password",
  "/email-verification",
  "/dashboard",
  "/markets",
  "/trade",
  "/convert",
  "/wallet",
  "/wallet/deposit",
  "/wallet/withdraw",
  "/wallet/withdraw/confirm",
  "/orders/open",
  "/orders/history",
  "/trades/history",
  "/settings",
  "/admin",
  "/admin/reconciliation"
];

/** Finds app/<groups>/<segments>/page.tsx, skipping route groups like (app). */
function hasPage(dir: string, segments: string[]): boolean {
  if (!segments.length && existsSync(join(dir, "page.tsx"))) return true;
  const entries = readdirSync(dir, { withFileTypes: true }).filter((entry) => entry.isDirectory());
  for (const entry of entries) {
    if (entry.name.startsWith("(") && entry.name.endsWith(")") && hasPage(join(dir, entry.name), segments)) return true;
    if (segments.length && entry.name === segments[0] && hasPage(join(dir, entry.name), segments.slice(1))) return true;
  }
  return false;
}

describe("routes", () => {
  it.each(routes)("%s has a page", (route) => {
    expect(hasPage(appDir, route.split("/").filter(Boolean))).toBe(true);
  });
});
