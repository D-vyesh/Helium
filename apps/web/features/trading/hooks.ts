"use client";

import { isCandle, isCandles, useLiveTicker } from "@/features/market-data/hooks";
import { heliumApi } from "@/lib/api/client";
import type { CandleResponse } from "@/lib/api/types";
import { aggregateBars, applyLastPrice, mergeCandles, timeframe, toBars, type Bar, type Timeframe } from "@/lib/market/candles";
import { queryKeys } from "@/lib/query/keys";
import { useMarketStream } from "@/lib/ws/market-stream";
import { useTradingStream, type TradingSocketEvent } from "@/lib/ws/trading-stream";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";

/** Fast O(1) patch for a single live candle update at the tail of an ordered list. */
export function upsertLiveCandle(current: readonly CandleResponse[] | undefined, incoming: CandleResponse, keep = 1500): CandleResponse[] {
  if (!current || current.length === 0) return [incoming];
  const last = current[current.length - 1];
  if (last.openTime === incoming.openTime) {
    const next = current.slice();
    next[next.length - 1] = incoming;
    return next;
  }
  const incomingMs = Date.parse(incoming.openTime);
  const lastMs = Date.parse(last.openTime);
  if (Number.isFinite(incomingMs) && Number.isFinite(lastMs) && incomingMs > lastMs) {
    const next = [...current, incoming];
    return next.length > keep ? next.slice(-keep) : next;
  }
  return mergeCandles(current, [incoming], keep);
}

export type ChartBars = {
  bars: Bar[];
  isLoading: boolean;
  error: unknown;
  /** "derived" when the timeframe was built in the browser from 1-minute candles. */
  source: "direct" | "derived";
  refetch: () => void;
};

/**
 * Bars for the chart at any timeframe.
 *
 * 1. Ask the API for the timeframe directly.
 * 2. If the API doesn't serve that timeframe, roll real 1-minute candles up
 *    into it, and merge pushed 1-minute candles as they arrive.
 *
 * Either way the live ticker moves the newest bar with every price update.
 */
export function useChartBars(symbol: string, label: Timeframe): ChartBars {
  const queryClient = useQueryClient();
  const frame = timeframe(label);
  const isMinute = frame.label === "1m";

  const direct = useQuery({
    queryKey: queryKeys.candles(symbol, frame.api),
    queryFn: () => heliumApi.candles(symbol, frame.api),
    enabled: Boolean(symbol) && !isMinute,
    retry: false,
    // Once the API says it doesn't serve this timeframe, stay on the 1-minute fallback.
    refetchInterval: (query) => (query.state.status === "error" ? false : 30_000)
  });

  const needMinutes = isMinute || direct.isError;
  const minuteKey = queryKeys.candles(symbol, "1m");

  const onCandles = useCallback(
    (event: { type: string; payload: unknown }) => {
      if (event.type === "candle" && isCandle(event.payload)) {
        const incoming = event.payload;
        queryClient.setQueryData<CandleResponse[]>(minuteKey, (current) => upsertLiveCandle(current, incoming));
        return;
      }
      if (event.type === "candles" && isCandles(event.payload)) {
        const incoming = event.payload as CandleResponse[];
        queryClient.setQueryData<CandleResponse[]>(minuteKey, (current) => mergeCandles(current, incoming));
      }
    },
    // minuteKey is derived from symbol
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [queryClient, symbol]
  );
  const candleStreamStatus = useMarketStream(needMinutes ? symbol : "", "candles", onCandles);

  const minutes = useQuery({
    queryKey: minuteKey,
    queryFn: () => heliumApi.candles(symbol, "1m"),
    enabled: Boolean(symbol) && needMinutes,
    refetchInterval: candleStreamStatus === "connected" ? false : 60_000
  });

  // The ticker moves the newest bar between candle updates. Its own timestamp decides which bar a
  // price belongs to, so a late or stalled ticker can't redraw an older bar or open a new one early.
  const ticker = useLiveTicker(symbol, { refetchInterval: 15_000 });
  const lastPrice = ticker.data?.lastPrice;
  const pricedAt = ticker.data?.updatedAt ? Date.parse(ticker.data.updatedAt) : Number.NaN;

  // Compute historical bars only when candle history changes — not on every rapid price tick.
  const baseBars = useMemo(() => {
    if (!needMinutes && direct.data) return toBars(direct.data);
    if (minutes.data) return aggregateBars(toBars(minutes.data), frame.label);
    return [];
  }, [needMinutes, direct.data, minutes.data, frame.label]);

  const bars = useMemo(() => {
    if (!baseBars.length) return baseBars;
    return Number.isFinite(pricedAt) ? applyLastPrice(baseBars, lastPrice, frame.label, pricedAt) : baseBars;
  }, [baseBars, lastPrice, pricedAt, frame.label]);

  const active = needMinutes ? minutes : direct;
  return {
    bars,
    isLoading: needMinutes ? minutes.isLoading || (direct.isFetching && !direct.isError && !isMinute) : direct.isLoading,
    error: active.error,
    source: needMinutes && !isMinute ? "derived" : "direct",
    refetch: () => void active.refetch()
  };
}

/** Refreshes orders, fills and balances when the private trading stream reports a change. */
export function useTradingEvents() {
  const queryClient = useQueryClient();
  const onEvent = useCallback(
    (event: TradingSocketEvent) => {
      if (event.type !== "order") return;
      for (const key of [queryKeys.openOrders, queryKeys.orderHistory, queryKeys.trades, queryKeys.balances, queryKeys.dashboardPortfolio]) {
        void queryClient.invalidateQueries({ queryKey: key });
      }
    },
    [queryClient]
  );
  return useTradingStream(onEvent);
}

export function usePreferences() {
  return useQuery({ queryKey: queryKeys.preferences, queryFn: heliumApi.preferences, staleTime: 5 * 60_000 });
}

/** Per-browser UI state (chart tools, panel choices) that doesn't belong on the server. */
export function useLocalState<T>(key: string, initial: T) {
  const [value, setValue] = useState<T>(initial);
  const initialRef = useRef(initial);
  useEffect(() => {
    try {
      const raw = window.localStorage.getItem(key);
      setValue(raw !== null ? (JSON.parse(raw) as T) : initialRef.current);
    } catch {
      // Storage may be blocked; fall back to the default.
      setValue(initialRef.current);
    }
  }, [key]);
  const update = useCallback(
    (next: T | ((current: T) => T)) => {
      setValue((current) => {
        const resolved = typeof next === "function" ? (next as (current: T) => T)(current) : next;
        try {
          window.localStorage.setItem(key, JSON.stringify(resolved));
        } catch {
          // Optional persistence.
        }
        return resolved;
      });
    },
    [key]
  );
  return [value, update] as const;
}
