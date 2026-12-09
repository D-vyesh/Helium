import { describe, expect, it } from "vitest";
import type { CandleResponse } from "@/lib/api/types";
import { aggregateBars, applyLastPrice, bucketStart, chartUpdateKind, mergeCandles, timeframe, toBars, type Bar } from "@/lib/market/candles";

const minute = 60_000;
const at = (iso: string) => Date.parse(iso);
const bar = (iso: string, open: number, high: number, low: number, close: number, volume = 1): Bar => ({ time: at(iso) / 1000, open, high, low, close, volume });
const candle = (openTime: string, close: number): CandleResponse => ({ openTime, open: close, high: close, low: close, close, volume: 1 }) as CandleResponse;

describe("timeframe", () => {
  it("accepts UI labels and API codes", () => {
    expect(timeframe("1H").api).toBe("1h");
    expect(timeframe("4h").label).toBe("4H");
    expect(timeframe("1M").label).toBe("1M");
  });

  it("falls back to 1m for unknown input", () => {
    expect(timeframe("7m").label).toBe("1m");
    expect(timeframe(null).label).toBe("1m");
  });
});

describe("bucketStart", () => {
  it("floors to the start of the period", () => {
    expect(bucketStart(at("2026-12-09T10:47:30Z"), "15m")).toBe(at("2026-12-09T10:45:00Z"));
    expect(bucketStart(at("2026-12-09T10:47:30Z"), "4H")).toBe(at("2026-12-09T08:00:00Z"));
    expect(bucketStart(at("2026-12-09T10:47:30Z"), "1D")).toBe(at("2026-12-09T00:00:00Z"));
  });

  it("opens weeks on Monday", () => {
    // 2026-12-09 is a Wednesday.
    expect(bucketStart(at("2026-12-09T10:00:00Z"), "1W")).toBe(at("2026-12-07T00:00:00Z"));
    expect(bucketStart(at("2026-12-07T00:00:00Z"), "1W")).toBe(at("2026-12-07T00:00:00Z"));
  });

  it("opens months on the first, whatever their length", () => {
    expect(bucketStart(at("2026-02-28T23:59:00Z"), "1M")).toBe(at("2026-02-01T00:00:00Z"));
  });
});

describe("toBars and mergeCandles", () => {
  it("sorts, de-duplicates and drops unparseable times", () => {
    const bars = toBars([candle("2026-12-09T10:01:00Z", 2), candle("2026-12-09T10:00:00Z", 1), candle("2026-12-09T10:01:00Z", 3), candle("not a date", 9)]);
    expect(bars.map((item) => item.close)).toEqual([1, 3]);
  });

  it("replaces candles with the same open time and keeps the newest n", () => {
    const merged = mergeCandles([candle("2026-12-09T10:00:00Z", 1), candle("2026-12-09T10:01:00Z", 2)], [candle("2026-12-09T10:01:00Z", 5), candle("2026-12-09T10:02:00Z", 6)], 2);
    expect(merged.map((item) => item.close)).toEqual([5, 6]);
  });
});

describe("aggregateBars", () => {
  it("rolls 1-minute bars into 5-minute bars", () => {
    const minutes = [
      bar("2026-12-09T10:00:00Z", 10, 12, 9, 11),
      bar("2026-12-09T10:01:00Z", 11, 15, 10, 14),
      bar("2026-12-09T10:04:00Z", 14, 14, 8, 9),
      bar("2026-12-09T10:05:00Z", 9, 10, 9, 10)
    ];
    expect(aggregateBars(minutes, "5m")).toEqual([
      bar("2026-12-09T10:00:00Z", 10, 15, 8, 9, 3),
      bar("2026-12-09T10:05:00Z", 9, 10, 9, 10, 1)
    ]);
  });

  it("returns a copy for 1m", () => {
    const minutes = [bar("2026-12-09T10:00:00Z", 1, 1, 1, 1)];
    const out = aggregateBars(minutes, "1m");
    expect(out).toEqual(minutes);
    expect(out).not.toBe(minutes);
  });
});

describe("applyLastPrice", () => {
  const bars = [bar("2026-12-09T10:00:00Z", 10, 12, 9, 11)];

  it("updates the current bar", () => {
    const [current] = applyLastPrice(bars, 13, "5m", at("2026-12-09T10:03:00Z"));
    expect(current).toMatchObject({ high: 13, low: 9, close: 13 });
  });

  it("opens a new bar from the last close once the period has ended", () => {
    const out = applyLastPrice(bars, 8, "5m", at("2026-12-09T10:06:00Z"));
    expect(out).toHaveLength(2);
    expect(out[1]).toEqual({ time: at("2026-12-09T10:05:00Z") / 1000, open: 11, high: 11, low: 8, close: 8, volume: 0 });
  });

  it("ignores missing prices and prices older than the last bar", () => {
    expect(applyLastPrice(bars, null, "5m", at("2026-12-09T10:03:00Z"))).toEqual(bars);
    expect(applyLastPrice(bars, 50, "5m", at("2026-12-09T10:00:00Z") - 10 * minute)).toEqual(bars);
  });
});

describe("chartUpdateKind", () => {
  const history = [bar("2026-12-09T10:00:00Z", 1, 2, 1, 2), bar("2026-12-09T10:01:00Z", 2, 3, 2, 3), bar("2026-12-09T10:02:00Z", 3, 3, 3, 3)];
  const withLast = (close: number) => [...history.slice(0, -1), { ...history[2], high: Math.max(3, close), close }];

  it("sees no change in equal bars", () => {
    expect(chartUpdateKind(history, history.map((item) => ({ ...item })))).toBe("same");
    expect(chartUpdateKind([], [])).toBe("same");
  });

  it("sees a moving last bar", () => {
    expect(chartUpdateKind(history, withLast(3.5))).toBe("last");
  });

  it("sees a new bar, even when the one before it was finalised", () => {
    const next = [...withLast(3.2), bar("2026-12-09T10:03:00Z", 3.2, 3.2, 3.2, 3.2)];
    expect(chartUpdateKind(history, next)).toBe("append");
  });

  it("reloads when older bars changed or were trimmed", () => {
    const corrected = [{ ...history[0], close: 1.5 }, ...history.slice(1)];
    expect(chartUpdateKind(history, corrected)).toBe("replace");
    expect(chartUpdateKind(history, [...history.slice(1), bar("2026-12-09T10:03:00Z", 3, 3, 3, 3)])).toBe("replace");
  });

  it("reloads for a different series or more than one new bar", () => {
    const shifted = history.map((item) => ({ ...item, time: item.time + 3600 }));
    expect(chartUpdateKind(history, shifted)).toBe("replace");
    expect(chartUpdateKind(history, [...history, bar("2026-12-09T10:03:00Z", 3, 3, 3, 3), bar("2026-12-09T10:04:00Z", 3, 3, 3, 3)])).toBe("replace");
    expect(chartUpdateKind([], history)).toBe("replace");
  });
});
