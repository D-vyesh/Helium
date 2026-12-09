"use client";

import { CandlestickChart } from "@/components/charts/candlestick-chart";
import { AssetMark } from "@/components/ui/asset-mark";
import { PriceChange } from "@/components/ui/stat";
import { OrderBookLadder } from "@/features/market-data/components/order-book";
import { changePercent, pairLabel, useCandles, useLiveTicker, useMarkets } from "@/features/market-data/hooks";
import { formatPrice } from "@/lib/utils/format";

/** A live, read-only slice of the trading terminal for the homepage. */
export function TerminalPreview() {
  const markets = useMarkets();
  const market = markets.data?.find((item) => item.symbol === "BTCUSDT") ?? markets.data?.[0];
  const symbol = market?.symbol ?? "BTCUSDT";
  const ticker = useLiveTicker(symbol);
  const candles = useCandles(symbol, "1m", { limit: 180, refetchInterval: 30_000 });

  return (
    <div className="glass overflow-hidden rounded-xl shadow-lift">
      <div className="flex items-center gap-3 border-b border-white/[0.06] px-4 py-3">
        <span aria-hidden className="flex gap-1.5">
          <span className="h-2.5 w-2.5 rounded-full bg-white/10" />
          <span className="h-2.5 w-2.5 rounded-full bg-white/10" />
          <span className="h-2.5 w-2.5 rounded-full bg-white/10" />
        </span>
        <div className="ml-2 flex items-center gap-2.5">
          <AssetMark asset={market?.baseAsset ?? "BTC"} className="h-6 w-6 text-[0.5625rem]" />
          <span className="text-sm font-medium text-pearl">{pairLabel(symbol, market)}</span>
          <span className="num text-sm text-pearl/90">{formatPrice(ticker.data?.lastPrice)}</span>
          {ticker.data ? <PriceChange className="text-xs" value={changePercent(ticker.data)} /> : null}
        </div>
        <span className="ml-auto text-xs text-mist">1-minute candles</span>
      </div>
      <div className="grid md:grid-cols-[minmax(0,1fr)_280px]">
        <div className="min-h-[320px] border-white/[0.06] p-2 md:border-r">
          {candles.data?.length ? (
            <CandlestickChart candles={candles.data} className="h-[320px] md:h-[380px]" />
          ) : (
            <div className="grid h-[320px] place-items-center text-sm text-mist md:h-[380px]">{candles.isError ? "Chart data is unavailable right now." : "Loading chart…"}</div>
          )}
        </div>
        <div className="hidden py-3 md:block">
          <OrderBookLadder baseAsset={market?.baseAsset} className="h-[380px]" depth={9} quoteAsset={market?.quoteAsset} symbol={symbol} />
        </div>
      </div>
    </div>
  );
}
