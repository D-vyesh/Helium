"use client";

import type { CandleResponse, OrderBookView, PublicTrade, TickerResponse } from "@/lib/api/types";
import { create } from "zustand";

export type TickDirection = "up" | "down" | "neutral";

const MAX_TRADES_PER_SYMBOL = 80;

export type LiveMarketState = {
  tickers: Record<string, TickerResponse>;
  tickDirections: Record<string, TickDirection>;
  orderBooks: Record<string, OrderBookView>;
  trades: Record<string, PublicTrade[]>;
  latestCandles: Record<string, CandleResponse>;
  seedTicker: (symbol: string, ticker: TickerResponse) => void;
  seedOrderBook: (symbol: string, book: OrderBookView) => void;
  seedTrades: (symbol: string, trades: PublicTrade[]) => void;
  reset: () => void;
};

export function mergeTradeList(
  current: readonly PublicTrade[] | undefined,
  incoming: readonly PublicTrade[],
  limit = MAX_TRADES_PER_SYMBOL
): PublicTrade[] {
  if (!incoming.length) return current ? [...current] : [];
  const seen = new Set<string>();
  const merged: PublicTrade[] = [];
  for (const trade of incoming) {
    if (seen.has(trade.executionId)) continue;
    seen.add(trade.executionId);
    merged.push(trade);
    if (merged.length >= limit) return merged;
  }
  for (const trade of current ?? []) {
    if (seen.has(trade.executionId)) continue;
    seen.add(trade.executionId);
    merged.push(trade);
    if (merged.length >= limit) return merged;
  }
  return merged;
}

function isFresherTimestamp(incoming: string | null | undefined, existing: string | null | undefined): boolean {
  if (!existing) return true;
  if (!incoming) return false;
  const incomingMs = Date.parse(incoming);
  const existingMs = Date.parse(existing);
  if (!Number.isFinite(incomingMs)) return false;
  if (!Number.isFinite(existingMs)) return true;
  return incomingMs >= existingMs;
}

export const useLiveMarketStore = create<LiveMarketState>((set) => ({
  tickers: {},
  tickDirections: {},
  orderBooks: {},
  trades: {},
  latestCandles: {},

  seedTicker: (rawSymbol, ticker) => {
    const symbol = rawSymbol.toUpperCase();
    set((state) => {
      const existing = state.tickers[symbol];
      if (existing && !isFresherTimestamp(ticker.updatedAt, existing.updatedAt)) {
        return state;
      }
      const nextDirection: TickDirection =
        existing && ticker.lastPrice !== existing.lastPrice
          ? ticker.lastPrice > existing.lastPrice
            ? "up"
            : "down"
          : (state.tickDirections[symbol] ?? "neutral");
      return {
        tickers: { ...state.tickers, [symbol]: ticker },
        tickDirections:
          nextDirection === state.tickDirections[symbol]
            ? state.tickDirections
            : { ...state.tickDirections, [symbol]: nextDirection }
      };
    });
  },

  seedOrderBook: (rawSymbol, book) => {
    const symbol = rawSymbol.toUpperCase();
    set((state) => {
      const existing = state.orderBooks[symbol];
      if (existing && existing.lastUpdateId >= book.lastUpdateId) {
        return state;
      }
      return {
        orderBooks: { ...state.orderBooks, [symbol]: book }
      };
    });
  },

  seedTrades: (rawSymbol, trades) => {
    const symbol = rawSymbol.toUpperCase();
    set((state) => {
      const existing = state.trades[symbol];
      if (existing && existing.length > 0) {
        return state;
      }
      return {
        trades: { ...state.trades, [symbol]: trades.slice(0, MAX_TRADES_PER_SYMBOL) }
      };
    });
  },

  reset: () => {
    pendingTickers.clear();
    pendingBooks.clear();
    pendingTradeSnapshots.clear();
    pendingTradeDeltas.clear();
    pendingCandles.clear();
    cancelScheduledFlush();
    set({
      tickers: {},
      tickDirections: {},
      orderBooks: {},
      trades: {},
      latestCandles: {}
    });
  }
}));

/* ---- requestAnimationFrame coalescing buffer ---------------------------- */

const pendingTickers = new Map<string, TickerResponse>();
const pendingBooks = new Map<string, OrderBookView>();
const pendingTradeSnapshots = new Map<string, PublicTrade[]>();
const pendingTradeDeltas = new Map<string, PublicTrade[]>();
const pendingCandles = new Map<string, CandleResponse>();

let rafHandle: number | null = null;
let timeoutHandle: ReturnType<typeof setTimeout> | null = null;

function cancelScheduledFlush() {
  if (rafHandle !== null && typeof cancelAnimationFrame === "function") {
    cancelAnimationFrame(rafHandle);
    rafHandle = null;
  }
  if (timeoutHandle !== null) {
    clearTimeout(timeoutHandle);
    timeoutHandle = null;
  }
}

function scheduleFlush() {
  if (rafHandle !== null || timeoutHandle !== null) return;
  if (typeof requestAnimationFrame === "function") {
    rafHandle = requestAnimationFrame(() => {
      rafHandle = null;
      flushLiveMarketUpdates();
    });
  } else {
    timeoutHandle = setTimeout(() => {
      timeoutHandle = null;
      flushLiveMarketUpdates();
    }, 16);
  }
}

/**
 * Flushes all buffered WebSocket market updates into Zustand in one atomic
 * commit per animation frame (~60 FPS ceiling). Exported for unit tests.
 */
export function flushLiveMarketUpdates(): void {
  if (
    pendingTickers.size === 0 &&
    pendingBooks.size === 0 &&
    pendingTradeSnapshots.size === 0 &&
    pendingTradeDeltas.size === 0 &&
    pendingCandles.size === 0
  ) {
    return;
  }

  const tickersBatch = new Map(pendingTickers);
  const booksBatch = new Map(pendingBooks);
  const tradeSnapshotsBatch = new Map(pendingTradeSnapshots);
  const tradeDeltasBatch = new Map(pendingTradeDeltas);
  const candlesBatch = new Map(pendingCandles);

  pendingTickers.clear();
  pendingBooks.clear();
  pendingTradeSnapshots.clear();
  pendingTradeDeltas.clear();
  pendingCandles.clear();

  useLiveMarketStore.setState((state) => {
    let nextTickers = state.tickers;
    let nextDirections = state.tickDirections;
    let nextBooks = state.orderBooks;
    let nextTrades = state.trades;
    let nextCandles = state.latestCandles;

    if (tickersBatch.size > 0) {
      nextTickers = { ...state.tickers };
      let directionsCloned = false;
      tickersBatch.forEach((ticker, symbol) => {
        const prev = state.tickers[symbol];
        nextTickers[symbol] = ticker;
        if (prev && ticker.lastPrice !== prev.lastPrice) {
          const dir: TickDirection = ticker.lastPrice > prev.lastPrice ? "up" : "down";
          if (nextDirections[symbol] !== dir) {
            if (!directionsCloned) {
              nextDirections = { ...state.tickDirections };
              directionsCloned = true;
            }
            nextDirections[symbol] = dir;
          }
        }
      });
    }

    if (booksBatch.size > 0) {
      nextBooks = { ...state.orderBooks };
      booksBatch.forEach((book, symbol) => {
        const prev = state.orderBooks[symbol];
        if (!prev || book.lastUpdateId >= prev.lastUpdateId) {
          nextBooks[symbol] = book;
        }
      });
    }

    if (tradeSnapshotsBatch.size > 0 || tradeDeltasBatch.size > 0) {
      nextTrades = { ...state.trades };
      tradeSnapshotsBatch.forEach((snapshot, symbol) => {
        nextTrades[symbol] = snapshot.slice(0, MAX_TRADES_PER_SYMBOL);
      });
      tradeDeltasBatch.forEach((delta, symbol) => {
        nextTrades[symbol] = mergeTradeList(nextTrades[symbol], delta, MAX_TRADES_PER_SYMBOL);
      });
    }

    if (candlesBatch.size > 0) {
      nextCandles = { ...state.latestCandles };
      candlesBatch.forEach((candle, symbol) => {
        nextCandles[symbol] = candle;
      });
    }

    return {
      tickers: nextTickers,
      tickDirections: nextDirections,
      orderBooks: nextBooks,
      trades: nextTrades,
      latestCandles: nextCandles
    };
  });
}

export function enqueueLiveTicker(ticker: TickerResponse): void {
  pendingTickers.set(ticker.market.toUpperCase(), ticker);
  scheduleFlush();
}

export function enqueueLiveTickers(tickers: readonly TickerResponse[]): void {
  for (const ticker of tickers) {
    pendingTickers.set(ticker.market.toUpperCase(), ticker);
  }
  if (tickers.length > 0) {
    scheduleFlush();
  }
}

export function enqueueLiveOrderBook(book: OrderBookView): void {
  pendingBooks.set(book.marketSymbol.toUpperCase(), book);
  scheduleFlush();
}

export function enqueueLiveTradesSnapshot(symbol: string, trades: PublicTrade[]): void {
  const key = symbol.toUpperCase();
  pendingTradeSnapshots.set(key, trades);
  pendingTradeDeltas.delete(key);
  scheduleFlush();
}

export function enqueueLiveTradeDelta(symbol: string, delta: PublicTrade[]): void {
  if (delta.length === 0) return;
  const key = symbol.toUpperCase();
  const existing = pendingTradeDeltas.get(key);
  // Newest trades come first in both backend deltas and store lists.
  pendingTradeDeltas.set(key, existing ? [...delta, ...existing] : [...delta]);
  scheduleFlush();
}

export function enqueueLiveCandle(candle: CandleResponse): void {
  pendingCandles.set(candle.market.toUpperCase(), candle);
  scheduleFlush();
}
