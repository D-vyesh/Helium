"use client";

import { AssetMark } from "@/components/ui/asset-mark";
import { buttonClass } from "@/components/ui/button";
import { Search } from "@/components/ui/search";
import { EmptyState, ErrorState } from "@/components/ui/state";
import { PriceChange } from "@/components/ui/stat";
import type { MarketView } from "@/lib/api/types";
import { cn } from "@/lib/utils/cn";
import { formatCompact, formatPrice } from "@/lib/utils/format";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useMemo, useState } from "react";
import { changePercent, pairLabel, useMarkets, useTickers } from "../hooks";

type SortKey = "pair" | "price" | "change" | "volume";

/**
 * Markets with live prices. `searchable` adds a filter box and sortable
 * headers (Markets page); the homepage shows the plain list.
 */
export function MarketTable({ searchable = false, className }: Readonly<{ searchable?: boolean; className?: string }> = {}) {
  const router = useRouter();
  const markets = useMarkets();
  const symbols = useMemo(() => (markets.data ?? []).map((market) => market.symbol), [markets.data]);
  const tickers = useTickers(symbols);
  const [search, setSearch] = useState("");
  const [sort, setSort] = useState<{ key: SortKey; desc: boolean }>({ key: "volume", desc: true });

  const rows = useMemo(() => {
    const needle = search.trim().toLowerCase();
    const list = (markets.data ?? []).filter(
      (market) => !needle || market.symbol.toLowerCase().includes(needle) || market.baseAsset.toLowerCase().includes(needle)
    );
    const value = (market: MarketView): number | string => {
      const ticker = tickers.bySymbol.get(market.symbol);
      if (sort.key === "pair") return market.symbol;
      if (sort.key === "price") return ticker?.lastPrice ?? -Infinity;
      if (sort.key === "change") return changePercent(ticker) ?? -Infinity;
      return ticker?.quoteVolume24h ?? -Infinity;
    };
    return [...list].sort((left, right) => {
      const a = value(left);
      const b = value(right);
      const result = typeof a === "string" && typeof b === "string" ? a.localeCompare(b) : (a as number) - (b as number);
      return sort.desc ? -result : result;
    });
  }, [markets.data, search, sort, tickers.bySymbol]);

  if (markets.isError) {
    return <ErrorState className={className} error={markets.error} onRetry={() => void markets.refetch()} title="Markets are unavailable" />;
  }

  const header = (key: SortKey, label: string, align: "left" | "right" = "right", extra?: string) => {
    const active = sort.key === key;
    const content = searchable ? (
      <button
        className={cn("inline-flex items-center gap-1 rounded-sm hover:text-pearl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring", active && "text-pearl")}
        onClick={() => setSort((current) => ({ key, desc: current.key === key ? !current.desc : key !== "pair" }))}
        type="button"
      >
        {label}
        <span aria-hidden className="w-2 text-[0.625rem]">
          {active ? (sort.desc ? "↓" : "↑") : ""}
        </span>
      </button>
    ) : (
      label
    );
    return (
      <th
        aria-sort={searchable && active ? (sort.desc ? "descending" : "ascending") : undefined}
        className={cn("px-3 py-3 sm:px-4 text-xs font-medium text-mist", align === "right" ? "text-right" : "text-left", extra)}
        scope="col"
      >
        {content}
      </th>
    );
  };

  return (
    <div className={cn("space-y-4", className)}>
      {searchable ? (
        <div className="flex flex-wrap items-center justify-between gap-3">
          <Search aria-label="Search markets" className="w-full max-w-xs" onChange={(event) => setSearch(event.target.value)} placeholder="Search by coin or pair" value={search} />
          <p className="text-xs text-mist">{markets.data ? `${rows.length} of ${markets.data.length} markets` : null}</p>
        </div>
      ) : null}
      <div className="panel overflow-x-auto rounded-lg">
        <table className="w-full border-collapse text-sm sm:min-w-[640px]">
          <caption className="sr-only">Markets with last price, 24-hour change, range and volume</caption>
          <thead className="border-b border-border/70">
            <tr>
              {header("pair", "Pair", "left")}
              {header("price", "Last price")}
              {header("change", "24h change")}
              <th className="hidden px-3 py-3 sm:px-4 text-right text-xs font-medium text-mist lg:table-cell" scope="col">
                24h range
              </th>
              {header("volume", "24h volume", "right", "hidden sm:table-cell")}
              <th className="hidden w-px px-3 py-3 sm:px-4 sm:table-cell" scope="col">
                <span className="sr-only">Action</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {markets.isLoading
              ? Array.from({ length: 3 }, (_, index) => (
                  <tr className="border-b border-border/40 last:border-0" key={index}>
                    <td className="px-3 py-3.5 sm:px-4" colSpan={6}>
                      <div className="h-5 animate-pulse rounded-sm bg-white/[0.04]" />
                    </td>
                  </tr>
                ))
              : rows.map((market) => {
                  const ticker = tickers.bySymbol.get(market.symbol);
                  const href = `/trade?symbol=${market.symbol}`;
                  return (
                    <tr
                      className="group cursor-pointer border-b border-border/40 transition-colors last:border-0 hover:bg-white/[0.025]"
                      key={market.symbol}
                      onClick={() => router.push(href)}
                    >
                      <td className="px-3 py-3 sm:px-4">
                        <Link className="flex items-center gap-3 rounded-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring" href={href} onClick={(event) => event.stopPropagation()}>
                          <AssetMark asset={market.baseAsset} className="max-sm:hidden" />
                          <span>
                            <span className="block font-medium text-pearl">{pairLabel(market.symbol, market)}</span>
                            {!market.enabled ? <span className="block text-xs text-warning">Trading paused</span> : null}
                          </span>
                        </Link>
                      </td>
                      <td className="num px-3 py-3 sm:px-4 text-right font-medium text-pearl">{ticker ? formatPrice(ticker.lastPrice) : <Dash />}</td>
                      <td className="px-3 py-3 sm:px-4 text-right">{ticker ? <PriceChange value={changePercent(ticker)} /> : <Dash />}</td>
                      <td className="num hidden px-3 py-3 sm:px-4 text-right text-mist lg:table-cell">
                        {ticker ? (
                          <>
                            {formatPrice(ticker.lowPrice24h)} <span className="text-mist/50">to</span> {formatPrice(ticker.highPrice24h)}
                          </>
                        ) : (
                          <Dash />
                        )}
                      </td>
                      <td className="num hidden px-3 py-3 sm:px-4 text-right text-pearl/90 sm:table-cell">
                        {ticker ? (
                          <>
                            {formatCompact(ticker.quoteVolume24h)} <span className="text-xs text-mist">{market.quoteAsset}</span>
                          </>
                        ) : (
                          <Dash />
                        )}
                      </td>
                      <td className="hidden px-3 py-3 sm:px-4 text-right sm:table-cell">
                        <span className={buttonClass({ variant: "secondary", size: "sm", className: "pointer-events-none opacity-0 transition-opacity group-hover:opacity-100 max-lg:opacity-100" })} aria-hidden>
                          Trade
                        </span>
                      </td>
                    </tr>
                  );
                })}
          </tbody>
        </table>
        {!markets.isLoading && !rows.length ? (
          <EmptyState
            detail={search ? "Try a different coin or pair." : "No markets are listed yet."}
            framed={false}
            title={search ? `No markets match “${search}”` : "No markets yet"}
          />
        ) : null}
      </div>
    </div>
  );
}

function Dash() {
  return <span className="text-mist/50">—</span>;
}
