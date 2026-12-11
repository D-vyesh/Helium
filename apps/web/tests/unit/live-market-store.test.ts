import {
  enqueueLiveTicker,
  enqueueLiveTradeDelta,
  enqueueLiveTradesSnapshot,
  flushLiveMarketUpdates,
  mergeTradeList,
  useLiveMarketStore
} from "@/features/market-data/live-market-store";
import { upsertLiveCandle } from "@/features/trading/hooks";
import type { CandleResponse, PublicTrade, TickerResponse } from "@/lib/api/types";
import { beforeEach, describe, expect, it } from "vitest";

function ticker(lastPrice: number, updatedAt: string, overrides: Partial<TickerResponse> = {}): TickerResponse {
  return {
    market: "BTCUSDT",
    lastPrice,
    openPrice24h: 63000,
    highPrice24h: 65000,
    lowPrice24h: 62000,
    volume24h: 1000,
    quoteVolume24h: 64_000_000,
    tradeCount24h: 500,
    bestBid: lastPrice - 0.5,
    bestAsk: lastPrice + 0.5,
    spread: 1,
    enabled: true,
    updatedAt,
    ...overrides
  };
}

function trade(id: string, price: number): PublicTrade {
  return {
    executionId: id,
    market: "BTCUSDT",
    price,
    quantity: 0.25,
    quoteQuantity: price * 0.25,
    buyerMaker: false,
    sequence: Number(id),
    tradedAt: "2026-01-01T00:00:01Z"
  };
}

describe("live-market-store", () => {
  beforeEach(() => {
    useLiveMarketStore.getState().reset();
  });

  it("coalesces multiple buffered ticker ticks per frame and tracks directional color", () => {
    enqueueLiveTicker(ticker(64000, "2026-01-01T00:00:01.000Z"));
    flushLiveMarketUpdates();
    expect(useLiveMarketStore.getState().tickers.BTCUSDT.lastPrice).toBe(64000);
    expect(useLiveMarketStore.getState().tickDirections.BTCUSDT).toBeUndefined();

    // Multiple rapid ticks before the next frame coalesce to the latest price and mark direction "up"
    enqueueLiveTicker(ticker(64010, "2026-01-01T00:00:01.050Z"));
    enqueueLiveTicker(ticker(64025, "2026-01-01T00:00:01.100Z"));
    flushLiveMarketUpdates();
    expect(useLiveMarketStore.getState().tickers.BTCUSDT.lastPrice).toBe(64025);
    expect(useLiveMarketStore.getState().tickDirections.BTCUSDT).toBe("up");

    // A book-ticker update with the same lastPrice preserves the directional color
    enqueueLiveTicker(ticker(64025, "2026-01-01T00:00:01.150Z", { bestBid: 64024.9, bestAsk: 64025.1 }));
    flushLiveMarketUpdates();
    expect(useLiveMarketStore.getState().tickDirections.BTCUSDT).toBe("up");

    // Downward tick flips direction to "down"
    enqueueLiveTicker(ticker(64020, "2026-01-01T00:00:01.200Z"));
    flushLiveMarketUpdates();
    expect(useLiveMarketStore.getState().tickDirections.BTCUSDT).toBe("down");
  });

  it("does not allow a stale REST seed to overwrite a fresher WebSocket ticker", () => {
    enqueueLiveTicker(ticker(64500, "2026-01-01T00:00:10.000Z"));
    flushLiveMarketUpdates();

    useLiveMarketStore.getState().seedTicker("BTCUSDT", ticker(64100, "2026-01-01T00:00:05.000Z"));
    expect(useLiveMarketStore.getState().tickers.BTCUSDT.lastPrice).toBe(64500);
  });

  it("merges trade deltas without duplicates and caps list length", () => {
    enqueueLiveTradesSnapshot("BTCUSDT", [trade("2", 64002), trade("1", 64001)]);
    flushLiveMarketUpdates();

    enqueueLiveTradeDelta("BTCUSDT", [trade("4", 64004), trade("3", 64003), trade("2", 64002)]);
    flushLiveMarketUpdates();

    const list = useLiveMarketStore.getState().trades.BTCUSDT;
    expect(list.map((t) => t.executionId)).toEqual(["4", "3", "2", "1"]);

    const capped = mergeTradeList(
      Array.from({ length: 80 }, (_, idx) => trade(String(idx + 1), 64000)),
      [trade("999", 64999)],
      80
    );
    expect(capped).toHaveLength(80);
    expect(capped[0].executionId).toBe("999");
  });

  it("patches single live candles in O(1) at the tail", () => {
    const base: CandleResponse[] = [
      {
        market: "BTCUSDT",
        interval: "1m",
        openTime: "2026-01-01T00:00:00Z",
        closeTime: "2026-01-01T00:00:59Z",
        open: 64000,
        high: 64050,
        low: 63990,
        close: 64010,
        volume: 10,
        quoteVolume: 640100,
        tradeCount: 20,
        closed: false
      }
    ];

    const updatedSame = upsertLiveCandle(base, { ...base[0], close: 64040, high: 64060 });
    expect(updatedSame).toHaveLength(1);
    expect(updatedSame[0].close).toBe(64040);

    const appended = upsertLiveCandle(updatedSame, {
      ...base[0],
      openTime: "2026-01-01T00:01:00Z",
      closeTime: "2026-01-01T00:01:59Z",
      open: 64040,
      close: 64080
    });
    expect(appended).toHaveLength(2);
    expect(appended[1].close).toBe(64080);
  });
});
