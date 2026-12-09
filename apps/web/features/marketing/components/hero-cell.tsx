"use client";

import { EmissionSpectrum } from "@/components/brand/emission-spectrum";
import { PriceArea } from "@/components/charts/price-area";
import { AssetMark } from "@/components/ui/asset-mark";
import { PriceChange } from "@/components/ui/stat";
import { changePercent, pairLabel, useCandles, useLiveTicker, useMarkets } from "@/features/market-data/hooks";
import { cn } from "@/lib/utils/cn";
import { formatCompact, formatPrice } from "@/lib/utils/format";
import { useRef } from "react";

const PREFERRED = "BTCUSDT";

/**
 * The hero's "gas cell": a glass panel with the live price of the lead
 * market and helium's emission lines drawing in beneath it.
 */
export function HeroCell({ className }: Readonly<{ className?: string }>) {
  const markets = useMarkets();
  const market = markets.data?.find((item) => item.symbol === PREFERRED) ?? markets.data?.[0];
  const symbol = market?.symbol ?? PREFERRED;
  const ticker = useLiveTicker(symbol);
  const candles = useCandles(symbol, "1m", { limit: 120 });

  const last = ticker.data?.lastPrice;
  const previous = useRef<number | undefined>(undefined);
  const tick = last !== undefined && previous.current !== undefined && last !== previous.current ? (last > previous.current ? "up" : "down") : null;
  previous.current = last;

  const unavailable = ticker.isError || markets.isError;
  const closes = (candles.data ?? []).map((candle) => candle.close);

  return (
    <div className={cn("glass relative overflow-hidden rounded-xl shadow-lift", className)}>
      <div aria-hidden className="spectrum-hairline absolute inset-x-0 top-0 h-px opacity-70" />
      <div className="p-6 sm:p-7">
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <AssetMark asset={market?.baseAsset ?? "BTC"} />
            <div>
              <p className="text-sm font-medium text-pearl">{pairLabel(symbol, market)}</p>
              <p className="text-xs text-mist">Last price</p>
            </div>
          </div>
          <LiveLabel status={unavailable ? "down" : ticker.streamStatus === "connected" ? "live" : "polling"} />
        </div>

        <div className="mt-6 flex flex-wrap items-end justify-between gap-x-4 gap-y-2">
          {unavailable ? (
            <p className="text-sm text-mist">Live prices are unavailable right now.</p>
          ) : (
            <>
              <p className="num text-display-lg font-semibold leading-none tracking-[-0.03em] text-pearl">
                {last !== undefined ? (
                  <span className={cn("rounded-sm", tick === "up" && "motion-safe:animate-tick-up", tick === "down" && "motion-safe:animate-tick-down")} key={last}>
                    {formatPrice(last)}
                  </span>
                ) : (
                  <span className="inline-block h-10 w-56 animate-pulse rounded-md bg-white/[0.05] align-bottom" />
                )}
                <span className="ml-2 text-sm font-medium tracking-normal text-mist">{market?.quoteAsset ?? "USDT"}</span>
              </p>
              {ticker.data ? <PriceChange className="text-sm" value={changePercent(ticker.data)} variant="pill" /> : null}
            </>
          )}
        </div>

        <PriceArea className="mt-6 h-28" label={closes.length > 1 ? `${pairLabel(symbol, market)} over the last ${closes.length} minutes` : undefined} values={closes} />

        <dl className="mt-5 grid grid-cols-3 gap-4 border-t border-white/[0.06] pt-4">
          <HeroStat label="24h high" value={formatPrice(ticker.data?.highPrice24h)} />
          <HeroStat label="24h low" value={formatPrice(ticker.data?.lowPrice24h)} />
          <HeroStat label={`24h volume`} value={ticker.data ? `${formatCompact(ticker.data.quoteVolume24h)} ${market?.quoteAsset ?? ""}` : "—"} />
        </dl>
      </div>

      <div className="relative border-t border-white/[0.06] bg-black/20 px-6 pb-4 pt-9 sm:px-7">
        <EmissionSpectrum animate className="h-28" />
      </div>
    </div>
  );
}

function HeroStat({ label, value }: Readonly<{ label: string; value: string }>) {
  return (
    <div className="min-w-0">
      <dt className="text-xs text-mist">{label}</dt>
      <dd className="num mt-1 truncate text-sm font-medium text-pearl">{value}</dd>
    </div>
  );
}

function LiveLabel({ status }: Readonly<{ status: "live" | "polling" | "down" }>) {
  const label = status === "live" ? "Live" : status === "polling" ? "Updating" : "Offline";
  return (
    <span className="inline-flex items-center gap-2 rounded-full border border-white/[0.08] bg-white/[0.03] px-2.5 py-1 text-xs text-mist">
      <span
        aria-hidden
        className={cn("h-1.5 w-1.5 rounded-full", status === "live" && "bg-buy motion-safe:animate-pulse", status === "polling" && "bg-ion", status === "down" && "bg-mist/60")}
      />
      {label}
    </span>
  );
}
