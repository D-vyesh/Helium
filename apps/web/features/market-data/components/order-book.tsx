"use client";

import { EmptyState, ErrorState } from "@/components/ui/state";
import type { BookOrder } from "@/lib/api/types";
import { cn } from "@/lib/utils/cn";
import { formatFixed, formatPercent, formatPrice } from "@/lib/utils/format";
import { ArrowDown, ArrowUp } from "lucide-react";
import { memo, useMemo } from "react";
import { useLiveOrderBook, useLiveTicker, useMarkets } from "../hooks";

export type BookLevel = { price: number; quantity: number; cumulative: number };

/** Groups resting orders by price and adds a running cumulative size from the touch outwards. */
export function toLevels(orders: readonly BookOrder[], side: "bid" | "ask", depth: number): BookLevel[] {
  if (orders.length === 0) return [];
  // Fast path: live exchange snapshots arrive already strictly sorted with unique prices.
  let preSortedUnique = true;
  for (let i = 1; i < orders.length; i += 1) {
    const prev = orders[i - 1].price;
    const curr = orders[i].price;
    if (side === "bid" ? curr >= prev : curr <= prev) {
      preSortedUnique = false;
      break;
    }
  }
  if (preSortedUnique) {
    const count = Math.min(orders.length, depth);
    const out: BookLevel[] = new Array(count);
    let running = 0;
    for (let i = 0; i < count; i += 1) {
      const { price, remainingQuantity } = orders[i];
      running += remainingQuantity;
      out[i] = { price, quantity: remainingQuantity, cumulative: running };
    }
    return out;
  }

  const byPrice = new Map<number, number>();
  for (const order of orders) {
    byPrice.set(order.price, (byPrice.get(order.price) ?? 0) + order.remainingQuantity);
  }
  const sorted = [...byPrice.entries()].sort(([left], [right]) => (side === "bid" ? right - left : left - right)).slice(0, depth);
  let running = 0;
  return sorted.map(([price, quantity]) => {
    running += quantity;
    return { price, quantity, cumulative: running };
  });
}

/**
 * Price ladder: asks above (best ask nearest the middle), spread and last
 * price in the middle, bids below. Depth bars show cumulative size.
 */
export function OrderBookLadder({
  symbol,
  baseAsset = "",
  quoteAsset = "USDT",
  depth = 12,
  onPriceSelect,
  className
}: Readonly<{
  symbol: string;
  baseAsset?: string;
  quoteAsset?: string;
  depth?: number;
  onPriceSelect?: (price: number) => void;
  className?: string;
}>) {
  const book = useLiveOrderBook(symbol);
  const ticker = useLiveTicker(symbol);
  const markets = useMarkets();
  const digits = markets.data?.find((item) => item.symbol === symbol)?.quantityScale ?? 4;

  const { bids, asks, maxCumulative } = useMemo(() => {
    const bidLevels = toLevels(book.data?.bids ?? [], "bid", depth);
    const askLevels = toLevels(book.data?.asks ?? [], "ask", depth);
    const max = Math.max(bidLevels.at(-1)?.cumulative ?? 0, askLevels.at(-1)?.cumulative ?? 0, Number.EPSILON);
    return { bids: bidLevels, asks: askLevels, maxCumulative: max };
  }, [book.data, depth]);

  if (book.isLoading) return <LadderSkeleton className={className} rows={depth} />;
  if (book.isError) return <ErrorState className={className} error={book.error} onRetry={() => void book.refetch()} title="Order book unavailable" />;

  const bestBid = bids[0]?.price;
  const bestAsk = asks[0]?.price;
  const spread = bestBid !== undefined && bestAsk !== undefined ? bestAsk - bestBid : null;
  const spreadPct = spread !== null && bestAsk ? (spread / bestAsk) * 100 : null;
  const last = ticker.data?.lastPrice;
  const open = ticker.data?.openPrice24h;
  const direction =
    ticker.tickDirection !== "neutral"
      ? ticker.tickDirection
      : last !== undefined && open
        ? last >= open
          ? "up"
          : "down"
        : null;

  return (
    <div className={cn("flex min-h-0 flex-col text-xs", className)}>
      <div className="grid grid-cols-3 gap-2 px-3 pb-1.5 text-[0.6875rem] text-mist/80">
        <span>Price{quoteAsset ? ` (${quoteAsset})` : ""}</span>
        <span className="text-right">Amount{baseAsset ? ` (${baseAsset})` : ""}</span>
        <span className="text-right">Total</span>
      </div>
      {!bids.length && !asks.length ? (
        <EmptyState className="flex-1" detail="Resting orders appear here as soon as they're placed." framed={false} title="No orders on the book" />
      ) : (
        <>
          <div className="flex flex-1 flex-col justify-end overflow-hidden" role="list" aria-label="Asks">
            {[...asks].reverse().map((level) => (
              <LadderRow digits={digits} key={`a-${level.price}`} level={level} max={maxCumulative} onSelect={onPriceSelect} side="ask" />
            ))}
          </div>
          <div className="my-1 flex items-center justify-between gap-3 border-y border-border/60 bg-white/[0.02] px-3 py-2">
            <span className={cn("num flex items-center gap-1 text-[0.9375rem] font-semibold", direction === "up" && "text-buy", direction === "down" && "text-sell", !direction && "text-pearl")}>
              {last !== undefined ? formatPrice(last) : "—"}
              {direction === "up" ? <ArrowUp aria-label="Up on the day" className="h-3.5 w-3.5" /> : null}
              {direction === "down" ? <ArrowDown aria-label="Down on the day" className="h-3.5 w-3.5" /> : null}
            </span>
            <span className="num text-[0.6875rem] text-mist">
              Spread {spread !== null ? formatPrice(spread) : "—"}
              {spreadPct !== null ? ` (${formatPercent(spreadPct, 3).replace("+", "")})` : ""}
            </span>
          </div>
          <div className="flex flex-1 flex-col overflow-hidden" role="list" aria-label="Bids">
            {bids.map((level) => (
              <LadderRow digits={digits} key={`b-${level.price}`} level={level} max={maxCumulative} onSelect={onPriceSelect} side="bid" />
            ))}
          </div>
        </>
      )}
    </div>
  );
}

const LadderRow = memo(function LadderRow({
  level,
  max,
  side,
  digits,
  onSelect
}: Readonly<{ level: BookLevel; max: number; side: "bid" | "ask"; digits: number; onSelect?: (price: number) => void }>) {
  const ratio = Math.min(1, Math.max(0, level.cumulative / max));
  const content = (
    <>
      <span
        aria-hidden
        className={cn(
          "pointer-events-none absolute inset-y-px inset-x-0 origin-right rounded-l-sm will-change-transform",
          side === "bid" ? "bg-buy/[0.09]" : "bg-sell/[0.09]"
        )}
        style={{ transform: `scaleX(${ratio})` }}
      />
      {/* Screen-reader words sit between the visible figures (sr-only is absolutely positioned, so the grid ignores them). */}
      <span className="sr-only">{onSelect ? "Use price " : "Price "}</span>
      <span className={cn("num relative text-left font-medium", side === "bid" ? "text-buy" : "text-sell")}>{formatPrice(level.price)}</span>
      <span className="sr-only">, amount </span>
      <span className="num relative text-right text-pearl/90">{formatFixed(level.quantity, digits)}</span>
      <span className="sr-only">, total </span>
      <span className="num relative text-right text-mist">{formatFixed(level.cumulative, Math.min(digits, 4))}</span>
    </>
  );
  const rowClass = "relative grid w-full grid-cols-3 gap-2 px-3 py-[3px] leading-5";
  if (!onSelect) {
    return (
      <div className={rowClass} role="listitem">
        {content}
      </div>
    );
  }
  return (
    <div role="listitem">
      <button
        className={cn(rowClass, "transition-colors hover:bg-white/[0.04] focus-visible:bg-white/[0.06] focus-visible:outline-none")}
        onClick={() => onSelect(level.price)}
        type="button"
      >
        {content}
      </button>
    </div>
  );
});

function LadderSkeleton({ rows, className }: Readonly<{ rows: number; className?: string }>) {
  return (
    <div aria-busy="true" className={cn("space-y-1 px-3 py-2", className)} role="status">
      {Array.from({ length: Math.min(rows * 2, 24) }, (_, index) => (
        <div className="h-4 animate-pulse rounded-sm bg-white/[0.04]" key={index} style={{ width: `${55 + ((index * 37) % 45)}%`, marginLeft: "auto" }} />
      ))}
      <span className="sr-only">Loading order book</span>
    </div>
  );
}
