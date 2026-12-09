import { describe, expect, it } from "vitest";
import { formatAmount, formatCompact, formatFixed, formatPercent, formatPrice, formatUsd, humanize, shortTime, truncateMiddle } from "@/lib/utils/format";

describe("formatters", () => {
  it("shows a dash for missing values", () => {
    for (const format of [formatAmount, formatPrice, formatUsd, formatPercent, formatCompact]) {
      expect(format(null)).toBe("—");
      expect(format(undefined)).toBe("—");
      expect(format(Number.NaN)).toBe("—");
    }
    expect(formatFixed(null, 2)).toBe("—");
  });

  it("formats amounts without trailing zeros", () => {
    expect(formatAmount(1234.5)).toBe("1,234.5");
    expect(formatAmount(0.123456789)).toBe("0.12345679");
    expect(formatAmount(0.123456789, 4)).toBe("0.1235");
  });

  it("pads fixed amounts so columns line up", () => {
    expect(formatFixed(12, 2)).toBe("12.00");
    expect(formatFixed(1234.567, 2)).toBe("1,234.57");
  });

  it("chooses price precision by magnitude", () => {
    expect(formatPrice(104239.5)).toBe("104,239.50");
    expect(formatPrice(3.14159)).toBe("3.1416");
    expect(formatPrice(0.0123456)).toBe("0.012346");
    expect(formatPrice(0.000012345)).toBe("0.00001235");
  });

  it("formats dollars and percentages", () => {
    expect(formatUsd(1234.5)).toBe("$1,234.50");
    expect(formatUsd(-12)).toBe("-$12.00");
    expect(formatPercent(1.234)).toBe("+1.23%");
    expect(formatPercent(-0.5)).toBe("-0.50%");
    expect(formatPercent(0)).toBe("0.00%");
  });

  it("compacts large volumes", () => {
    expect(formatCompact(1_250_000)).toBe("1.25M");
    expect(formatCompact(340_000)).toBe("340K");
  });

  it("turns enum values into sentence case", () => {
    expect(humanize("PARTIALLY_FILLED")).toBe("Partially filled");
    expect(humanize("stop-limit")).toBe("Stop limit");
    expect(humanize("")).toBe("—");
  });

  it("formats times on a 24-hour clock", () => {
    expect(shortTime("2026-12-09T13:05:09Z")).toBe("13:05:09");
  });

  it("shortens long identifiers in the middle", () => {
    expect(truncateMiddle("0x1234567890abcdef1234")).toBe("0x1234…1234");
    expect(truncateMiddle("short")).toBe("short");
  });
});
