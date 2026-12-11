"use client";

import { heliumApi } from "@/lib/api/client";
import type { CandleResponse, MarketView, OrderBookView, PublicTrade, TickerResponse } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { useMarketStream, type MarketSocketEvent, type StreamStatus } from "@/lib/ws/market-stream";
import { useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { useCallback, useEffect, useMemo, useRef } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  enqueueLiveOrderBook,
  enqueueLiveTicker,
  enqueueLiveTickers,
  enqueueLiveTradeDelta,
  enqueueLiveTradesSnapshot,
  useLiveMarketStore,
  type TickDirection
} from "./live-market-store";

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

export function isTickers(payload: unknown): payload is TickerResponse[] {
  return Array.isArray(payload) && payload.every((item) => isTicker(item));
}

export function isOrderBook(payload: unknown): payload is OrderBookView {
  return typeof payload === "object" && payload !== null && "bids" in payload && "asks" in payload;
}

export function isTrades(payload: unknown): payload is PublicTrade[] {
  return Array.isArray(payload) && payload.every((item) => typeof item === "object" && item !== null && "price" in item && "quantity" in item);
}

export function isCandle(payload: unknown): payload is CandleResponse {
  return typeof payload === "object" && payload !== null && !Array.isArray(payload) && "openTime" in payload && "close" in payload;
}

export function isCandles(payload: unknown): payload is CandleResponse[] {
  return Array.isArray(payload) && payload.every((item) => isCandle(item));
}

/**
 * Legacy helper kept for compatibility: writes pushed payloads straight into
 * the query cache and throttles fallback invalidations for unrecognized events.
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

/* ---- queries ------------------------------------------------------------ */

export function useMarkets() {
  return useQuery({ queryKey: queryKeys.markets, queryFn: heliumApi.markets, staleTime: 60_000 });
}

/**
 * Subscribes to the shared `ALL/TICKERS` WebSocket stream for multi-market
 * views (Markets table, Market Switcher, Dashboard, Wallet valuation) while
 * falling back to REST polling only when the WebSocket is disconnected.
 */
export function useTickers(symbols: readonly string[], refetchInterval = 5000) {
  const active = symbols.length > 0;
  const onEvent = useCallback((event: MarketSocketEvent) => {
    if (event.type === "tickers" && isTickers(event.payload)) {
      enqueueLiveTickers(event.payload);
    } else if (event.type === "ticker" && isTicker(event.payload)) {
      enqueueLiveTicker(event.payload);
    }
  }, []);
  const streamStatus = useMarketStream(active ? "ALL" : "", "all-tickers", active ? onEvent : undefined);
  const liveConnected = streamStatus === "connected";

  const rest = useQueries({
    queries: symbols.map((symbol) => ({
      queryKey: queryKeys.ticker(symbol),
      queryFn: () => heliumApi.ticker(symbol),
      refetchInterval: liveConnected ? false : refetchInterval,
      staleTime: liveConnected ? 60_000 : 0
    })),
    combine: (results) => {
      const bySymbol = new Map<string, TickerResponse>();
      results.forEach((result, index) => {
        if (result.data) bySymbol.set((symbols[index] ?? result.data.market).toUpperCase(), result.data);
      });
      return {
        bySymbol,
        isLoading: results.some((result) => result.isLoading),
        isError: results.length > 0 && results.every((result) => result.isError)
      };
    }
  });

  const liveTickers = useLiveMarketStore((state) => state.tickers);
  const tickDirections = useLiveMarketStore((state) => state.tickDirections);

  const bySymbol = useMemo(() => {
    const merged = new Map<string, TickerResponse>(rest.bySymbol);
    for (const symbol of symbols) {
      const key = symbol.toUpperCase();
      const live = liveTickers[key];
      if (live) merged.set(key, live);
    }
    return merged;
  }, [rest.bySymbol, symbols, liveTickers]);

  return {
    bySymbol,
    tickDirections,
    streamStatus,
    isLoading: rest.isLoading && bySymbol.size === 0,
    isError: rest.isError && bySymbol.size === 0
  };
}

type LiveOptions = { live?: boolean; refetchInterval?: number };

export function useLiveTicker(symbol: string, { live = true, refetchInterval = 10_000 }: LiveOptions = {}) {
  const key = symbol.toUpperCase();
  const queryClient = useQueryClient();
  const lastFallback = useRef(0);

  const onEvent = useCallback(
    (event: MarketSocketEvent) => {
      if (event.type === "ticker" && isTicker(event.payload)) {
        enqueueLiveTicker(event.payload);
        return;
      }
      if (event.type === "heartbeat" || event.type === "connected") return;
      const now = Date.now();
      if (now - lastFallback.current >= 1000) {
        lastFallback.current = now;
        void queryClient.invalidateQueries({ queryKey: queryKeys.ticker(symbol) });
      }
    },
    [queryClient, symbol]
  );

  const status = useMarketStream(live && Boolean(symbol) ? symbol : "", "ticker", live && Boolean(symbol) ? onEvent : undefined);
  const query = useQuery({
    queryKey: queryKeys.ticker(symbol),
    queryFn: () => heliumApi.ticker(symbol),
    refetchInterval: live && status === "connected" ? false : refetchInterval,
    staleTime: live && status === "connected" ? 60_000 : 0,
    enabled: Boolean(symbol)
  });

  useEffect(() => {
    if (symbol && query.data) {
      useLiveMarketStore.getState().seedTicker(symbol, query.data);
    }
  }, [symbol, query.data]);

  const liveData = useLiveMarketStore((state) => (key ? state.tickers[key] : undefined));
  const tickDirection = useLiveMarketStore<TickDirection>((state) => (key ? (state.tickDirections[key] ?? "neutral") : "neutral"));

  return {
    ...query,
    data: liveData ?? query.data,
    tickDirection,
    streamStatus: status as StreamStatus
  };
}

/**
 * Fine-grained selector for components like OrderTicket that only care about
 * best bid / best ask and last price without re-rendering on 24h volume ticks.
 */
export function useLiveQuote(symbol: string) {
  const key = symbol.toUpperCase();
  const onEvent = useCallback((event: MarketSocketEvent) => {
    if (event.type === "ticker" && isTicker(event.payload)) {
      enqueueLiveTicker(event.payload);
    }
  }, []);
  const status = useMarketStream(symbol || "", "ticker", symbol ? onEvent : undefined);

  const query = useQuery({
    queryKey: queryKeys.ticker(symbol),
    queryFn: () => heliumApi.ticker(symbol),
    refetchInterval: status === "connected" ? false : 10_000,
    staleTime: status === "connected" ? 60_000 : 0,
    enabled: Boolean(symbol)
  });

  useEffect(() => {
    if (symbol && query.data) {
      useLiveMarketStore.getState().seedTicker(symbol, query.data);
    }
  }, [symbol, query.data]);

  const quote = useLiveMarketStore(
    useShallow((state) => {
      const ticker = key ? state.tickers[key] : undefined;
      return {
        lastPrice: ticker?.lastPrice,
        bestBid: ticker?.bestBid ?? 0,
        bestAsk: ticker?.bestAsk ?? 0
      };
    })
  );

  return {
    lastPrice: quote.lastPrice ?? query.data?.lastPrice,
    bestBid: quote.bestBid || query.data?.bestBid || null,
    bestAsk: quote.bestAsk || query.data?.bestAsk || null,
    streamStatus: status as StreamStatus
  };
}

export function useLiveOrderBook(symbol: string, { live = true, refetchInterval = 10_000 }: LiveOptions = {}) {
  const key = symbol.toUpperCase();
  const queryClient = useQueryClient();
  const lastFallback = useRef(0);

  const onEvent = useCallback(
    (event: MarketSocketEvent) => {
      if (event.type === "orderbook" && isOrderBook(event.payload)) {
        enqueueLiveOrderBook(event.payload);
        return;
      }
      if (event.type === "heartbeat" || event.type === "connected") return;
      const now = Date.now();
      if (now - lastFallback.current >= 1000) {
        lastFallback.current = now;
        void queryClient.invalidateQueries({ queryKey: queryKeys.orderBook(symbol) });
      }
    },
    [queryClient, symbol]
  );

  const status = useMarketStream(live && Boolean(symbol) ? symbol : "", "orderbook", live && Boolean(symbol) ? onEvent : undefined);
  const query = useQuery({
    queryKey: queryKeys.orderBook(symbol),
    queryFn: () => heliumApi.orderBook(symbol),
    refetchInterval: live && status === "connected" ? false : refetchInterval,
    staleTime: live && status === "connected" ? 60_000 : 0,
    enabled: Boolean(symbol)
  });

  useEffect(() => {
    if (symbol && query.data) {
      useLiveMarketStore.getState().seedOrderBook(symbol, query.data);
    }
  }, [symbol, query.data]);

  const liveData = useLiveMarketStore((state) => (key ? state.orderBooks[key] : undefined));

  return {
    ...query,
    data: liveData ?? query.data,
    streamStatus: status as StreamStatus
  };
}

export function useLiveTrades(symbol: string, { live = true, refetchInterval = 10_000 }: LiveOptions = {}) {
  const key = symbol.toUpperCase();
  const queryClient = useQueryClient();
  const lastFallback = useRef(0);

  const onEvent = useCallback(
    (event: MarketSocketEvent) => {
      if (event.type === "trade_delta" && isTrades(event.payload)) {
        enqueueLiveTradeDelta(symbol, event.payload);
        return;
      }
      if (event.type === "trades" && isTrades(event.payload)) {
        enqueueLiveTradesSnapshot(symbol, event.payload);
        return;
      }
      if (event.type === "heartbeat" || event.type === "connected") return;
      const now = Date.now();
      if (now - lastFallback.current >= 1000) {
        lastFallback.current = now;
        void queryClient.invalidateQueries({ queryKey: queryKeys.publicTrades(symbol) });
      }
    },
    [queryClient, symbol]
  );

  const status = useMarketStream(live && Boolean(symbol) ? symbol : "", "trades", live && Boolean(symbol) ? onEvent : undefined);
  const query = useQuery({
    queryKey: queryKeys.publicTrades(symbol),
    queryFn: () => heliumApi.publicTrades(symbol),
    refetchInterval: live && status === "connected" ? false : refetchInterval,
    staleTime: live && status === "connected" ? 60_000 : 0,
    enabled: Boolean(symbol)
  });

  useEffect(() => {
    if (symbol && query.data) {
      useLiveMarketStore.getState().seedTrades(symbol, query.data);
    }
  }, [symbol, query.data]);

  const liveData = useLiveMarketStore((state) => (key ? state.trades[key] : undefined));

  return {
    ...query,
    data: liveData ?? query.data,
    streamStatus: status as StreamStatus
  };
}

export function useCandles(symbol: string, interval = "1m", { limit, refetchInterval = 60_000 }: { limit?: number; refetchInterval?: number } = {}) {
  return useQuery({
    queryKey: [...queryKeys.candles(symbol, interval), limit ?? "default"],
    queryFn: () => heliumApi.candles(symbol, interval, limit),
    refetchInterval,
    enabled: Boolean(symbol)
  });
}
