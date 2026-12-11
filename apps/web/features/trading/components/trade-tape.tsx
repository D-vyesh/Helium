"use client";

import { ScrollRegion } from "@/components/ui/scroll-region";
import { EmptyState, ErrorState } from "@/components/ui/state";
import { useLiveTrades, useMarkets } from "@/features/market-data/hooks";
import type { PublicTrade } from "@/lib/api/types";
import { cn } from "@/lib/utils/cn";
import { formatFixed, formatPrice, shortTime } from "@/lib/utils/format";
import { memo } from "react";

const TradeRow = memo(function TradeRow({ trade, digits }: Readonly<{ trade: PublicTrade; digits: number }>) {
  return (
    <li className="grid grid-cols-3 gap-2 px-3 py-[3px] leading-5">
      <span className={cn("num font-medium", trade.buyerMaker ? "text-sell" : "text-buy")}>{formatPrice(trade.price)}</span>
      <span className="num text-right text-pearl/90">{formatFixed(trade.quantity, digits)}</span>
      <span className="num text-right text-mist">{shortTime(trade.tradedAt)}</span>
    </li>
  );
});

/** Latest public trades. Colour follows the taker: green when a buyer lifted the ask. */
export function TradeTape({ symbol, baseAsset, quoteAsset, limit = 40, className }: Readonly<{ symbol: string; baseAsset: string; quoteAsset: string; limit?: number; className?: string }>) {
  const trades = useLiveTrades(symbol);
  const markets = useMarkets();
  const digits = markets.data?.find((item) => item.symbol === symbol)?.quantityScale ?? 4;

  if (trades.isError) return <ErrorState className={className} error={trades.error} onRetry={() => void trades.refetch()} title="Trades unavailable" />;

  const rows = (trades.data ?? []).slice(0, limit);
  return (
    <div className={cn("flex min-h-0 flex-col text-xs", className)}>
      <div className="grid grid-cols-3 gap-2 px-3 pb-1.5 text-[0.6875rem] text-mist/80">
        <span>Price ({quoteAsset})</span>
        <span className="text-right">Amount ({baseAsset})</span>
        <span className="text-right">Time</span>
      </div>
      {trades.isLoading ? (
        <div aria-busy="true" className="space-y-1 px-3" role="status">
          {Array.from({ length: 10 }, (_, index) => (
            <div className="h-4 animate-pulse rounded-sm bg-white/[0.04]" key={index} />
          ))}
          <span className="sr-only">Loading trades</span>
        </div>
      ) : !rows.length ? (
        <EmptyState className="flex-1" detail="Trades appear here as orders match." framed={false} title="No trades yet" />
      ) : (
        <ScrollRegion as="ol" className="min-h-0 flex-1 overflow-y-auto" label="Recent trades">
          {rows.map((trade) => (
            <TradeRow digits={digits} key={trade.executionId} trade={trade} />
          ))}
        </ScrollRegion>
      )}
    </div>
  );
}
