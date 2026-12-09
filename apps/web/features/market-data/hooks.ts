"use client";

import { heliumApi } from "@/lib/api/client";
import type { CandleResponse, MarketView, OrderBookView, PublicTrade, TickerResponse } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { useMarketStream, type MarketChannel, type MarketSocketEvent, type StreamStatus } from "@/lib/ws/market-stream";
import { useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { useCallback, useRef } from "react";

/* ---- helpers ------------------------------------------------------------ */

export function changePercent(ticker: Pick<TickerResponse, "lastPrice" | "openPrice24h"> | null | undefined): number | null {
  if (!ticker || !ticker.openPrice24h) return null;
  return ((ticker.lastPrice - ticker.openPrice24h) / ticker.openPrice24h) * 100;
}

/** "BTCUSDT" → "BTC/USDT", using the market definition when we have it. */
export function pairLabel(symbol: string, market?: Pick<MarketView, "baseAsset" | "quoteAsset"> | null): string {
  if (market) return `${market.baseAsset}/${market.quoteAsset}`;
  const match = /^(.+?)(USDT|USDC|USD|BTC|ETH)$/.exec(symbol);
  return match ? `${match[1]}/${match[2]}` : symbol;
}

export function isTicker(payload: unknown): payload is TickerResponse {
  return typeof payload === "object" && payload !== null && "lastPrice" in payload && "market" in payload;
}

export function isOrderBook(payload: unknown): payload is OrderBookView {
  return typeof payload === "object" && payload !== null && "bids" in payload && "asks" in payload;
}

export function isTrades(payload: unknown): payload is PublicTrade[] {
  return Array.isArray(payload) && payload.every((item) => typeof item === "object" && item !== null && "price" in item && "quantity" in item);
}

export function isCandles(payload: unknown): payload is CandleResponse[] {
  return Array.isArray(payload) && payload.every((item) => typeof item === "object" && item !== null && "openTime" in item && "close" in item);
}

/**
 * Writes pushed payloads straight into the query cache. Anything else the
 * server sends (snapshots in another shape, resync hints) triggers a
 * throttled REST refetch, so REST stays the source of truth.
 */
export function useStreamQueryUpdater<T>(
  queryKey: readonly unknown[],
  expectedType: string,
  isPayload: (payload: unknown) => payload is T,
  minFallbackIntervalMs = 1000
) {
  const queryClient = useQueryClient();
  const lastRefresh = useRef(0);
  const keyRef = useRef(queryKey);
  keyRef.current = queryKey;
  return useCallback(
    (event: MarketSocketEvent) => {
      if (event.type === expectedType && isPayload(event.payload)) {
        queryClient.setQueryData(keyRef.current, event.payload);
        return;
      }
      if (event.type === "heartbeat" || event.type === "connected") return;
      const now = Date.now();
      if (now - lastRefresh.current >= minFallbackIntervalMs) {
        lastRefresh.current = now;
        void queryClient.invalidateQueries({ queryKey: keyRef.current });
      }
    },
    [expectedType, isPayload, minFallbackIntervalMs, queryClient]
  );
}

function useLiveChannel<T>(symbol: string, channel: MarketChannel, queryKey: readonly unknown[], isPayload: (payload: unknown) => payload is T, enabled: boolean) {
  const onEvent = useStreamQueryUpdater(queryKey, channel, isPayload);
  // When disabled we still call the hook (rules of hooks) but on an inert channel key.
  return useMarketStream(enabled ? symbol : "", channel, enabled ? onEvent : undefined);
}

/* ---- queries ------------------------------------------------------------ */

export function useMarkets() {
  return useQuery({ queryKey: queryKeys.markets, queryFn: heliumApi.markets, staleTime: 60_000 });
}

/** Polled tickers for many symbols (market lists). */
export function useTickers(symbols: readonly string[], refetchInterval = 5000) {
  return useQueries({
    queries: symbols.map((symbol) => ({
      queryKey: queryKeys.ticker(symbol),
      queryFn: () => heliumApi.ticker(symbol),
      refetchInterval
    })),
    combine: (results) => {
      const bySymbol = new Map<string, TickerResponse>();
      results.forEach((result, index) => {
        if (result.data) bySymbol.set(symbols[index] ?? result.data.market, result.data);
      });
      return { bySymbol, isLoading: results.some((result) => result.isLoading), isError: results.length > 0 && results.every((result) => result.isError) };
    }
  });
}

type LiveOptions = { live?: boolean; refetchInterval?: number };

export function useLiveTicker(symbol: string, { live = true, refetchInterval = 10_000 }: LiveOptions = {}) {
  const query = useQuery({ queryKey: queryKeys.ticker(symbol), queryFn: () => heliumApi.ticker(symbol), refetchInterval, enabled: Boolean(symbol) });
  const status = useLiveChannel(symbol, "ticker", queryKeys.ticker(symbol), isTicker, live && Boolean(symbol));
  return { ...query, streamStatus: status as StreamStatus };
}

export function useLiveOrderBook(symbol: string, { live = true, refetchInterval = 10_000 }: LiveOptions = {}) {
  const query = useQuery({ queryKey: queryKeys.orderBook(symbol), queryFn: () => heliumApi.orderBook(symbol), refetchInterval, enabled: Boolean(symbol) });
  const status = useLiveChannel(symbol, "orderbook", queryKeys.orderBook(symbol), isOrderBook, live && Boolean(symbol));
  return { ...query, streamStatus: status as StreamStatus };
}

export function useLiveTrades(symbol: string, { live = true, refetchInterval = 10_000 }: LiveOptions = {}) {
  const query = useQuery({ queryKey: queryKeys.publicTrades(symbol), queryFn: () => heliumApi.publicTrades(symbol), refetchInterval, enabled: Boolean(symbol) });
  const status = useLiveChannel(symbol, "trades", queryKeys.publicTrades(symbol), isTrades, live && Boolean(symbol));
  return { ...query, streamStatus: status as StreamStatus };
}

export function useCandles(symbol: string, interval = "1m", { limit, refetchInterval = 60_000 }: { limit?: number; refetchInterval?: number } = {}) {
  return useQuery({
    queryKey: [...queryKeys.candles(symbol, interval), limit ?? "default"],
    queryFn: () => heliumApi.candles(symbol, interval, limit),
    refetchInterval,
    enabled: Boolean(symbol)
  });
}
