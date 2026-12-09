import type { CandleResponse } from "@/lib/api/types";

/** Chart timeframes as shown in the UI, with the interval code the API expects. */
export const TIMEFRAMES = [
  { label: "1m", api: "1m", ms: 60_000 },
  { label: "5m", api: "5m", ms: 5 * 60_000 },
  { label: "15m", api: "15m", ms: 15 * 60_000 },
  { label: "30m", api: "30m", ms: 30 * 60_000 },
  { label: "1H", api: "1h", ms: 60 * 60_000 },
  { label: "4H", api: "4h", ms: 4 * 60 * 60_000 },
  { label: "1D", api: "1d", ms: 24 * 60 * 60_000 },
  { label: "1W", api: "1w", ms: 7 * 24 * 60 * 60_000 },
  { label: "1M", api: "1M", ms: 30 * 24 * 60 * 60_000 }
] as const;

export type Timeframe = (typeof TIMEFRAMES)[number]["label"];

export function timeframe(label: string | null | undefined) {
  const normalized = (label ?? "").trim();
  return (
    TIMEFRAMES.find((item) => item.label === normalized) ??
    TIMEFRAMES.find((item) => item.api === normalized) ??
    TIMEFRAMES.find((item) => item.label.toLowerCase() === normalized.toLowerCase()) ??
    TIMEFRAMES[0]
  );
}

/** A bar in chart form: time is UTC seconds at the bar's open. */
export type Bar = { time: number; open: number; high: number; low: number; close: number; volume: number };

const MONDAY_OFFSET_MS = 4 * 24 * 60 * 60_000; // 1970-01-01 was a Thursday; weeks open on Monday (UTC).

/** Opening time (ms, UTC) of the bucket that contains `timeMs`. */
export function bucketStart(timeMs: number, label: Timeframe): number {
  if (label === "1M") {
    const date = new Date(timeMs);
    return Date.UTC(date.getUTCFullYear(), date.getUTCMonth(), 1);
  }
  const { ms } = timeframe(label);
  if (label === "1W") {
    return Math.floor((timeMs - MONDAY_OFFSET_MS) / ms) * ms + MONDAY_OFFSET_MS;
  }
  return Math.floor(timeMs / ms) * ms;
}

/** API candles → strictly ascending, de-duplicated chart bars. */
export function toBars(candles: readonly CandleResponse[]): Bar[] {
  const byTime = new Map<number, Bar>();
  for (const candle of candles) {
    const time = Math.floor(Date.parse(candle.openTime) / 1000);
    if (!Number.isFinite(time)) continue;
    byTime.set(time, { time, open: candle.open, high: candle.high, low: candle.low, close: candle.close, volume: candle.volume });
  }
  return [...byTime.values()].sort((left, right) => left.time - right.time);
}

/** Merges pushed candles into a cached list, replacing any with the same open time. */
export function mergeCandles(current: readonly CandleResponse[] | undefined, incoming: readonly CandleResponse[], keep = 1500): CandleResponse[] {
  const byOpen = new Map<string, CandleResponse>();
  for (const candle of current ?? []) byOpen.set(candle.openTime, candle);
  for (const candle of incoming) byOpen.set(candle.openTime, candle);
  return [...byOpen.values()].sort((left, right) => Date.parse(left.openTime) - Date.parse(right.openTime)).slice(-keep);
}

/** Rolls 1-minute bars up into a larger timeframe. */
export function aggregateBars(bars: readonly Bar[], label: Timeframe): Bar[] {
  if (label === "1m") return [...bars];
  const out: Bar[] = [];
  let current: Bar | null = null;
  for (const bar of bars) {
    const start = bucketStart(bar.time * 1000, label) / 1000;
    if (!current || current.time !== start) {
      if (current) out.push(current);
      current = { time: start, open: bar.open, high: bar.high, low: bar.low, close: bar.close, volume: bar.volume };
    } else {
      current.high = Math.max(current.high, bar.high);
      current.low = Math.min(current.low, bar.low);
      current.close = bar.close;
      current.volume += bar.volume;
    }
  }
  if (current) out.push(current);
  return out;
}

/**
 * Folds the latest traded price into the current bar, or opens a new bar
 * when the price arrives after the last bar's period has ended.
 */
export function applyLastPrice(bars: readonly Bar[], price: number | null | undefined, label: Timeframe, nowMs: number): Bar[] {
  if (!bars.length || price === null || price === undefined || !Number.isFinite(price)) return [...bars];
  const last = bars[bars.length - 1];
  const start = bucketStart(nowMs, label) / 1000;
  if (start > last.time) {
    return [...bars, { time: start, open: last.close, high: Math.max(last.close, price), low: Math.min(last.close, price), close: price, volume: 0 }];
  }
  if (start < last.time) return [...bars];
  const updated: Bar = { ...last, high: Math.max(last.high, price), low: Math.min(last.low, price), close: price };
  return [...bars.slice(0, -1), updated];
}

export type ChartUpdateKind = "same" | "last" | "append" | "replace";

function sameBar(left: Bar, right: Bar) {
  return (
    left.time === right.time &&
    left.open === right.open &&
    left.high === right.high &&
    left.low === right.low &&
    left.close === right.close &&
    left.volume === right.volume
  );
}

/**
 * How `next` differs from `prev`, so the chart can patch its newest bars
 * instead of reloading everything:
 * - same: nothing changed;
 * - last: only the newest bar changed;
 * - append: one bar was added after it (the bar before may have changed too);
 * - replace: anything else, such as changed history, a new symbol or timeframe.
 */
export function chartUpdateKind(prev: readonly Bar[], next: readonly Bar[]): ChartUpdateKind {
  if (prev === next) return "same";
  if (!prev.length || !next.length) return prev.length === next.length ? "same" : "replace";
  const added = next.length - prev.length;
  if (added !== 0 && added !== 1) return "replace";
  const lastIndex = prev.length - 1;
  for (let index = 0; index < lastIndex; index += 1) {
    if (!sameBar(prev[index], next[index])) return "replace";
  }
  const prevLast = prev[lastIndex];
  if (next[lastIndex].time !== prevLast.time) return "replace";
  if (added === 1) return next[lastIndex + 1].time > prevLast.time ? "append" : "replace";
  return sameBar(prevLast, next[lastIndex]) ? "same" : "last";
}
