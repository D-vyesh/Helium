import { describe, expect, it } from "vitest";
import { allocationSlices } from "@/features/dashboard/allocation";
import { valueBalances, walletTotals } from "@/features/wallet/valuation-math";
import type { PortfolioAsset } from "@/lib/api/types";
import { chartColors } from "@/lib/theme/chart-colors";

const asset = (name: string, allocationPercent: number, marketValue = allocationPercent * 10) => ({ asset: name, allocationPercent, marketValue }) as PortfolioAsset;

describe("allocationSlices", () => {
  it("orders by size but colours by name, so a price move never repaints a segment", () => {
    const before = allocationSlices([asset("ETH", 30), asset("BTC", 60), asset("SOL", 10)]);
    const after = allocationSlices([asset("ETH", 70), asset("BTC", 20), asset("SOL", 10)]);
    expect(before.map((slice) => slice.asset)).toEqual(["BTC", "ETH", "SOL"]);
    expect(after.map((slice) => slice.asset)).toEqual(["ETH", "BTC", "SOL"]);
    const colour = (slices: typeof before, name: string) => slices.find((slice) => slice.asset === name)?.color;
    for (const name of ["BTC", "ETH", "SOL"]) expect(colour(after, name)).toBe(colour(before, name));
    expect(colour(before, "BTC")).toBe(chartColors.categorical[0]);
  });

  it("folds everything past the palette into Other", () => {
    const assets = ["A", "B", "C", "D", "E", "F", "G", "H"].map((name, index) => asset(name, 20 - index));
    const slices = allocationSlices(assets);
    expect(slices).toHaveLength(chartColors.categorical.length + 1);
    expect(slices.at(-1)).toMatchObject({ asset: "Other", percent: 14 + 13, value: 140 + 130, color: chartColors.other });
  });

  it("skips assets with no allocation", () => {
    expect(allocationSlices([asset("BTC", 100), asset("DUST", 0)]).map((slice) => slice.asset)).toEqual(["BTC"]);
  });
});

describe("wallet valuation", () => {
  const markets = new Map([
    ["BTC", "BTCUSDT"],
    ["ETH", "ETHUSDT"]
  ]);
  const prices: Record<string, number | null> = { BTCUSDT: 100000, ETHUSDT: null };
  const rows = valueBalances(
    [
      { asset: "USDT", available: 500, locked: 100 },
      { asset: "BTC", available: 0.01, locked: 0.005 },
      { asset: "ETH", available: 1, locked: 0 },
      { asset: "XYZ", available: 3, locked: 0 }
    ],
    markets,
    (symbol) => prices[symbol] ?? null
  );

  it("prices USDT at 1 and leaves unknown prices empty", () => {
    expect(rows.map((row) => [row.asset, row.value])).toEqual([
      ["BTC", 1500],
      ["USDT", 600],
      ["ETH", null],
      ["XYZ", null]
    ]);
    expect(rows.find((row) => row.asset === "XYZ")?.market).toBeNull();
  });

  it("totals only what it could price, and counts the rest", () => {
    const totals = walletTotals(rows);
    expect(totals.total).toBeCloseTo(2100);
    expect(totals.available).toBeCloseTo(1500);
    expect(totals.locked).toBeCloseTo(600);
    expect(totals.unpriced).toBe(2);
  });
});
