"use client";

import { isCandles, useLiveTicker } from "@/features/market-data/hooks";
import { heliumApi } from "@/lib/api/client";
import type { CandleResponse } from "@/lib/api/types";
import { aggregateBars, applyLastPrice, mergeCandles, timeframe, toBars, type Bar, type Timeframe } from "@/lib/market/candles";
import { queryKeys } from "@/lib/query/keys";
import { useMarketStream } from "@/lib/ws/market-stream";
import { useTradingStream, type TradingSocketEvent } from "@/lib/ws/trading-stream";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";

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
 * 1. Ask the API for the timeframe directly and keep the current bar moving
 *    with the live ticker.
 * 2. If the API doesn't serve that timeframe, roll real 1-minute candles up
 *    into it, and merge pushed 1-minute candles as they arrive.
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
  const minutes = useQuery({
    queryKey: minuteKey,
    queryFn: () => heliumApi.candles(symbol, "1m"),
    enabled: Boolean(symbol) && needMinutes,
    refetchInterval: 60_000
  });

  const onCandles = useCallback(
    (event: { type: string; payload: unknown }) => {
      if (event.type !== "candles" || !isCandles(event.payload)) return;
      const incoming = event.payload as CandleResponse[];
      queryClient.setQueryData<CandleResponse[]>(minuteKey, (current) => mergeCandles(current, incoming));
    },
    // minuteKey is derived from symbol
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [queryClient, symbol]
  );
  useMarketStream(needMinutes ? symbol : "", "candles", onCandles);

  // In direct mode the ticker keeps the newest bar current between refetches.
  const ticker = useLiveTicker(symbol, { live: !needMinutes, refetchInterval: 15_000 });
  const now = useNow(needMinutes ? null : 5_000);

  const bars = useMemo(() => {
    if (!needMinutes && direct.data) {
      return applyLastPrice(toBars(direct.data), ticker.data?.lastPrice, frame.label, now);
    }
    if (minutes.data) return aggregateBars(toBars(minutes.data), frame.label);
    return [];
  }, [needMinutes, direct.data, minutes.data, ticker.data?.lastPrice, frame.label, now]);

  const active = needMinutes ? minutes : direct;
  return {
    bars,
    isLoading: needMinutes ? minutes.isLoading || (direct.isFetching && !direct.isError && !isMinute) : direct.isLoading,
    error: active.error,
    source: needMinutes && !isMinute ? "derived" : "direct",
    refetch: () => void active.refetch()
  };
}

/** Wall-clock time that re-renders every `intervalMs` (null pauses it). */
function useNow(intervalMs: number | null) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (intervalMs === null) return;
    const id = window.setInterval(() => setNow(Date.now()), intervalMs);
    return () => window.clearInterval(id);
  }, [intervalMs]);
  return now;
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
