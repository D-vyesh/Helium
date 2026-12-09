"use client";

import { ChartCredit } from "@/components/charts/chart-credit";
import { PriceChart } from "@/components/charts/price-chart";
import { AssetMark } from "@/components/ui/asset-mark";
import { PriceChange } from "@/components/ui/stat";
import { OrderBookLadder } from "@/features/market-data/components/order-book";
import { changePercent, pairLabel, useLiveTicker, useMarkets } from "@/features/market-data/hooks";
import { useChartBars } from "@/features/trading/hooks";
import { formatPrice } from "@/lib/utils/format";

/** A live, read-only slice of the trading terminal for the homepage. */
export function TerminalPreview() {
  const markets = useMarkets();
  const market = markets.data?.find((item) => item.symbol === "BTCUSDT") ?? markets.data?.[0];
  const symbol = market?.symbol ?? "BTCUSDT";
  const ticker = useLiveTicker(symbol);
  // The same live data as the trade page: streamed 1-minute candles, moved by every ticker update.
  const chart = useChartBars(symbol, "1m");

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
        <span className="ml-auto hidden whitespace-nowrap text-xs text-mist sm:inline">1-minute candles</span>
      </div>
      <div className="grid md:grid-cols-[minmax(0,1fr)_280px]">
        <div className="min-h-[320px] border-white/[0.06] p-2 md:border-r">
          {chart.bars.length ? (
            <PriceChart bars={chart.bars} className="h-[320px] md:h-[380px]" resetKey={`${symbol}:1m`} />
          ) : (
            <div className="grid h-[320px] place-items-center text-sm text-mist md:h-[380px]">{chart.error ? "Chart data is unavailable right now." : "Loading chart…"}</div>
          )}
          <div className="flex justify-end px-1 pt-1">
            <ChartCredit />
          </div>
        </div>
        <div className="hidden py-3 md:block">
          <OrderBookLadder baseAsset={market?.baseAsset} className="h-[380px]" depth={9} quoteAsset={market?.quoteAsset} symbol={symbol} />
        </div>
      </div>
    </div>
  );
}
