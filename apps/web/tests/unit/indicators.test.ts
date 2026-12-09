import { describe, expect, it } from "vitest";
import { bollinger, ema, macd, rsi, sma } from "@/lib/market/indicators";

const closes = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10];

describe("sma", () => {
  it("averages the last n values and leaves the warm-up empty", () => {
    expect(sma(closes, 3)).toEqual([null, null, 2, 3, 4, 5, 6, 7, 8, 9]);
  });

  it("returns all nulls for a non-positive period", () => {
    expect(sma(closes, 0).every((value) => value === null)).toBe(true);
  });
});

describe("ema", () => {
  it("seeds with the simple average, then smooths", () => {
    const out = ema([2, 4, 6, 8], 3);
    expect(out.slice(0, 2)).toEqual([null, null]);
    expect(out[2]).toBe(4);
    // k = 2 / (3 + 1) = 0.5 → 8 * 0.5 + 4 * 0.5
    expect(out[3]).toBe(6);
  });

  it("returns all nulls when there is not enough data", () => {
    expect(ema([1, 2], 3)).toEqual([null, null]);
  });
});

describe("bollinger", () => {
  it("collapses onto the average when prices don't move", () => {
    const { middle, upper, lower } = bollinger([5, 5, 5, 5], 2, 2);
    expect(middle).toEqual([null, 5, 5, 5]);
    expect(upper).toEqual([null, 5, 5, 5]);
    expect(lower).toEqual([null, 5, 5, 5]);
  });

  it("uses the population standard deviation", () => {
    const { upper, lower } = bollinger([1, 3], 2, 2);
    // mean 2, deviation 1
    expect(upper[1]).toBe(4);
    expect(lower[1]).toBe(0);
  });
});

describe("rsi", () => {
  it("is 100 when prices only rise", () => {
    expect(rsi(closes, 3)[3]).toBe(100);
    expect(rsi(closes, 3).at(-1)).toBe(100);
  });

  it("is 0 when prices only fall", () => {
    expect(rsi([...closes].reverse(), 3).at(-1)).toBe(0);
  });

  it("stays between 0 and 100", () => {
    const zigzag = [10, 12, 11, 13, 12, 14, 13, 15, 14, 16, 15, 17];
    for (const value of rsi(zigzag, 4)) {
      if (value === null) continue;
      expect(value).toBeGreaterThanOrEqual(0);
      expect(value).toBeLessThanOrEqual(100);
    }
  });
});

describe("macd", () => {
  it("aligns with the input and leaves the warm-up empty", () => {
    const values = Array.from({ length: 40 }, (_, index) => 100 + index);
    const { line, signal, histogram } = macd(values, 3, 6, 4);
    expect(line).toHaveLength(40);
    expect(line[4]).toBeNull();
    expect(line[5]).not.toBeNull();
    expect(signal[7]).toBeNull();
    expect(signal[8]).not.toBeNull();
    expect(histogram[8]).toBeCloseTo((line[8] as number) - (signal[8] as number));
  });
});
