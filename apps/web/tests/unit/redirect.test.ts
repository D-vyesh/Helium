import { describe, expect, it } from "vitest";
import { safeNextPath } from "@/lib/auth/redirect";

describe("safeNextPath", () => {
  it("keeps same-origin paths", () => {
    expect(safeNextPath("/trade?market=ETHUSDT")).toBe("/trade?market=ETHUSDT");
    expect(safeNextPath("/settings")).toBe("/settings");
  });

  it.each([
    ["missing", null],
    ["empty", ""],
    ["absolute URL", "https://evil.example/steal"],
    ["protocol-relative URL", "//evil.example"],
    ["backslash trick", "/\\evil.example"],
    ["relative path", "dashboard"],
    ["javascript URL", "javascript:alert(1)"]
  ])("falls back for a %s", (_, value) => {
    expect(safeNextPath(value)).toBe("/dashboard");
  });

  it("uses the given fallback", () => {
    expect(safeNextPath(undefined, "/markets")).toBe("/markets");
  });
});
