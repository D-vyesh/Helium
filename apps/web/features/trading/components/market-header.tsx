"use client";

import { ScrollRegion } from "@/components/ui/scroll-region";
import { AssetMark } from "@/components/ui/asset-mark";
import { Search } from "@/components/ui/search";
import { SegmentedControl } from "@/components/ui/segmented";
import { PriceChange } from "@/components/ui/stat";
import { changePercent, pairLabel, useLiveTicker, useMarkets, useTickers } from "@/features/market-data/hooks";
import { heliumApi } from "@/lib/api/client";
import type { MarketView } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { cn } from "@/lib/utils/cn";
import { formatCompact, formatPrice } from "@/lib/utils/format";
import * as Popover from "@radix-ui/react-popover";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ChevronDown, Star } from "lucide-react";
import { useRouter } from "next/navigation";
import { useEffect, useMemo, useRef, useState } from "react";

export function MarketHeader({ symbol, market }: Readonly<{ symbol: string; market: MarketView | undefined }>) {
  const ticker = useLiveTicker(symbol);
  const data = ticker.data;
  const last = data?.lastPrice;
  const tick = ticker.tickDirection;

  const change = changePercent(data);
  const live = ticker.streamStatus === "connected";

  // Keep the browser tab title synced with the live price (throttled to ~500ms).
  const lastTitleUpdateRef = useRef(0);
  useEffect(() => {
    if (last === undefined) return;
    const now = Date.now();
    const pair = pairLabel(symbol, market);
    const apply = () => {
      lastTitleUpdateRef.current = Date.now();
      document.title = `${formatPrice(last)} | ${pair} | Helium`;
    };
    const elapsed = now - lastTitleUpdateRef.current;
    if (elapsed >= 500) {
      apply();
      return;
    }
    const timer = window.setTimeout(apply, 500 - elapsed);
    return () => window.clearTimeout(timer);
  }, [last, symbol, market]);

  useEffect(() => {
    const previousTitle = document.title;
    return () => {
      document.title = previousTitle;
    };
  }, []);

  const priceTone =
    tick === "up"
      ? "text-buy"
      : tick === "down"
        ? "text-sell"
        : change === null
          ? "text-pearl"
          : change >= 0
            ? "text-buy"
            : "text-sell";

  return (
    <div className="panel flex flex-wrap items-center gap-x-5 gap-y-2 rounded-lg px-3 py-2.5 sm:flex-nowrap sm:overflow-x-auto sm:px-4">
      {/* The visible pair name sits inside the market picker button, so the page heading is for screen readers. */}
      <h1 className="sr-only">Trade {pairLabel(symbol, market)}</h1>
      <MarketSwitcher market={market} symbol={symbol} />
      <div className="flex shrink-0 items-baseline gap-2.5">
        <span
          className={cn("num text-lg font-semibold tracking-[-0.01em] transition-colors duration-150 sm:text-xl", priceTone)}
        >
          {formatPrice(last)}
        </span>
        <PriceChange className="text-sm" value={change} />
      </div>
      <ScrollRegion as="dl" className="flex gap-6 overflow-x-auto text-xs max-sm:w-full sm:shrink-0" label="24-hour market statistics">
        <HeaderStat label="24h high" value={formatPrice(data?.highPrice24h)} />
        <HeaderStat label="24h low" value={formatPrice(data?.lowPrice24h)} />
        <HeaderStat label={`24h volume (${market?.baseAsset ?? "base"})`} value={formatCompact(data?.volume24h)} />
        <HeaderStat className="max-md:hidden" label={`24h volume (${market?.quoteAsset ?? "quote"})`} value={formatCompact(data?.quoteVolume24h)} />
      </ScrollRegion>
      <span className="ml-auto flex shrink-0 items-center gap-1.5 text-xs text-mist max-sm:hidden">
        <span aria-hidden className={cn("h-1.5 w-1.5 rounded-full", live ? "bg-buy" : "bg-warning")} />
        {live ? "Live" : "Reconnecting"}
      </span>
    </div>
  );
}

function HeaderStat({ label, value, className }: Readonly<{ label: string; value: string; className?: string }>) {
  return (
    <div className={className}>
      <dt className="whitespace-nowrap text-mist">{label}</dt>
      <dd className="num mt-0.5 text-pearl/90">{value}</dd>
    </div>
  );
}

function MarketSwitcher({ symbol, market }: Readonly<{ symbol: string; market: MarketView | undefined }>) {
  const router = useRouter();
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const [search, setSearch] = useState("");
  const [filter, setFilter] = useState<"all" | "favourites">("all");
  const markets = useMarkets();
  const symbols = useMemo(() => (markets.data ?? []).map((item) => item.symbol), [markets.data]);
  const tickers = useTickers(open ? symbols : []);
  const watchlist = useQuery({ queryKey: queryKeys.watchlist, queryFn: heliumApi.watchlist, enabled: open });
  const favourites = useMemo(() => new Set((watchlist.data ?? []).map((item) => item.marketSymbol)), [watchlist.data]);

  const rows = (markets.data ?? []).filter((item) => {
    const needle = search.trim().toLowerCase();
    if (needle && !item.symbol.toLowerCase().includes(needle) && !item.baseAsset.toLowerCase().includes(needle)) return false;
    return filter === "all" || favourites.has(item.symbol);
  });

  const toggleFavourite = async (target: string) => {
    if (favourites.has(target)) await heliumApi.removeWatchlistItem(target);
    else await heliumApi.upsertWatchlistItem({ marketSymbol: target, pinned: false, sortOrder: favourites.size });
    void queryClient.invalidateQueries({ queryKey: queryKeys.watchlist });
  };

  return (
    <Popover.Root onOpenChange={setOpen} open={open}>
      <Popover.Trigger className="flex shrink-0 items-center gap-2.5 rounded-md py-1 pl-1 pr-2 transition-colors hover:bg-white/[0.04] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring">
        <AssetMark asset={market?.baseAsset ?? symbol.slice(0, 3)} />
        <span className="text-left">
          <span className="block text-[0.9375rem] font-semibold leading-tight text-pearl">{pairLabel(symbol, market)}</span>
          <span className="block text-[0.6875rem] text-mist">Spot</span>
        </span>
        <ChevronDown aria-hidden className={cn("h-4 w-4 text-mist transition-transform", open && "rotate-180")} />
        <span className="sr-only">Change market</span>
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Content align="start" className="glass z-50 w-[min(24rem,calc(100vw-1.5rem))] rounded-lg p-3 shadow-lift animate-scale-in" sideOffset={8}>
          <div className="space-y-3">
            <Search aria-label="Search markets" autoFocus onChange={(event) => setSearch(event.target.value)} placeholder="Search by coin or pair" value={search} />
            <SegmentedControl
              className="w-full"
              label="Show"
              onChange={setFilter}
              options={[
                { value: "all", label: "All markets" },
                { value: "favourites", label: "Favourites" }
              ]}
              size="sm"
              value={filter}
            />
          </div>
          <ul className="mt-2 max-h-80 overflow-y-auto">
            {rows.map((item) => {
              const itemTicker = tickers.bySymbol.get(item.symbol);
              const favourite = favourites.has(item.symbol);
              return (
                <li className="flex items-center gap-1" key={item.symbol}>
                  <button
                    aria-label={favourite ? `Remove ${pairLabel(item.symbol, item)} from favourites` : `Add ${pairLabel(item.symbol, item)} to favourites`}
                    aria-pressed={favourite}
                    className="grid h-8 w-8 shrink-0 place-items-center rounded-sm text-mist hover:text-warning focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                    onClick={() => void toggleFavourite(item.symbol)}
                    type="button"
                  >
                    <Star aria-hidden className={cn("h-3.5 w-3.5", favourite && "fill-warning text-warning")} />
                  </button>
                  <button
                    aria-current={item.symbol === symbol ? "true" : undefined}
                    className={cn(
                      "grid flex-1 grid-cols-[1fr_auto_4.5rem] items-center gap-3 rounded-sm px-2 py-2 text-left text-sm transition-colors hover:bg-white/[0.05] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                      item.symbol === symbol && "bg-white/[0.06]"
                    )}
                    onClick={() => {
                      setOpen(false);
                      router.replace(`/trade?symbol=${item.symbol}`);
                    }}
                    type="button"
                  >
                    <span className="font-medium text-pearl">{pairLabel(item.symbol, item)}</span>
                    <span className="num text-pearl/90">{formatPrice(itemTicker?.lastPrice)}</span>
                    <span className="text-right">
                      <PriceChange className="text-xs" value={changePercent(itemTicker)} />
                    </span>
                  </button>
                </li>
              );
            })}
            {!rows.length ? (
              <li className="px-2 py-6 text-center text-sm text-mist">
                {filter === "favourites" && !search ? "Star a market to add it to your favourites." : "No markets match your search."}
              </li>
            ) : null}
          </ul>
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  );
}
