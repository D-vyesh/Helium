"use client";

import { Button, ButtonLink } from "@/components/ui/button";
import { Sheet } from "@/components/ui/dialog";
import { SegmentedControl } from "@/components/ui/segmented";
import { Skeleton } from "@/components/ui/skeleton";
import { EmptyState } from "@/components/ui/state";
import { Switch } from "@/components/ui/switch";
import { Tabs } from "@/components/ui/tabs";
import { OrderBookLadder } from "@/features/market-data/components/order-book";
import { pairLabel, useMarkets } from "@/features/market-data/hooks";
import { heliumApi } from "@/lib/api/client";
import type { MarketView, OrderSide } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { cn } from "@/lib/utils/cn";
import { useQuery } from "@tanstack/react-query";
import { useSearchParams } from "next/navigation";
import { useCallback, useState, useSyncExternalStore } from "react";
import { useLocalState, usePreferences, useTradingEvents } from "../hooks";
import { ChartPanel } from "./chart-panel";
import { MarketHeader } from "./market-header";
import { OrderTicket, type PricePick } from "./order-ticket";
import { TradeTape } from "./trade-tape";
import { BalancesTable, OPEN_STATUSES, OpenOrdersTable, OrderHistoryTable, TradeHistoryTable } from "./trading-panels";

type Layout = "wide" | "medium" | "narrow";

function useLayout(): Layout | null {
  const subscribe = useCallback((onChange: () => void) => {
    const queries = [window.matchMedia("(min-width: 1280px)"), window.matchMedia("(min-width: 1024px)")];
    queries.forEach((query) => query.addEventListener("change", onChange));
    return () => queries.forEach((query) => query.removeEventListener("change", onChange));
  }, []);
  return useSyncExternalStore<Layout | null>(
    subscribe,
    () => (window.matchMedia("(min-width: 1280px)").matches ? "wide" : window.matchMedia("(min-width: 1024px)").matches ? "medium" : "narrow"),
    () => null
  );
}

export function TradingTerminal() {
  const params = useSearchParams();
  const preferences = usePreferences();
  const markets = useMarkets();
  const symbol = (params.get("symbol") ?? preferences.data?.defaultMarket ?? "BTCUSDT").toUpperCase();
  const market = markets.data?.find((item) => item.symbol === symbol);
  const layout = useLayout();
  useTradingEvents();

  const [pricePick, setPricePick] = useState<PricePick | null>(null);
  const pick = useCallback((price: number) => setPricePick({ price, nonce: Date.now() }), []);
  const [sheetSide, setSheetSide] = useState<OrderSide | null>(null);

  if (markets.isError) {
    return <EmptyState detail="We couldn't load the list of markets. Check your connection and reload the page." title="Markets are unavailable" />;
  }
  if (markets.data && !market) {
    return (
      <EmptyState
        action={<ButtonLink href="/trade?symbol=BTCUSDT">Open BTC/USDT</ButtonLink>}
        detail={`We don't list ${pairLabel(symbol)}. Pick another market to trade.`}
        title="Market not found"
      />
    );
  }
  if (!market || !layout) return <TerminalSkeleton />;

  const book = <OrderBookLadder baseAsset={market.baseAsset} className="h-full" depth={layout === "wide" ? 14 : 18} onPriceSelect={(price) => (layout === "narrow" ? (pick(price), setSheetSide("BUY")) : pick(price))} quoteAsset={market.quoteAsset} symbol={symbol} />;
  const tape = <TradeTape baseAsset={market.baseAsset} className="h-full" quoteAsset={market.quoteAsset} symbol={symbol} />;

  return (
    <div className="space-y-2">
      <MarketHeader market={market} symbol={symbol} />

      {layout === "wide" ? (
        <div className="grid h-[calc(100dvh-10.5rem)] min-h-[600px] grid-cols-[minmax(0,1fr)_17.5rem_20rem] gap-2">
          <ChartPanel className="h-full" symbol={symbol} />
          <div className="panel flex min-h-0 flex-col overflow-hidden rounded-lg">
            <PanelTitle>Order book</PanelTitle>
            <div className="min-h-0 flex-[3]">{book}</div>
            <PanelTitle className="border-t border-border/70">Recent trades</PanelTitle>
            <div className="min-h-0 flex-[2]">{tape}</div>
          </div>
          <TicketPanel market={market} pricePick={pricePick} symbol={symbol} />
        </div>
      ) : layout === "medium" ? (
        <div className="grid h-[calc(100dvh-10.5rem)] min-h-[600px] grid-cols-[minmax(0,1fr)_20rem] gap-2">
          <ViewSwitcher book={book} symbol={symbol} tape={tape} />
          <TicketPanel market={market} pricePick={pricePick} symbol={symbol} />
        </div>
      ) : (
        <>
          <ViewSwitcher book={book} className="h-[calc(100dvh-25.25rem)] min-h-[368px]" symbol={symbol} tape={tape} />
          <div className="fixed inset-x-2 bottom-[5.25rem] z-30 grid grid-cols-2 gap-2 rounded-xl border border-white/[0.06] bg-canvas/85 p-2 backdrop-blur-md">
            <Button onClick={() => setSheetSide("BUY")} size="lg" variant="buy">
              Buy {market.baseAsset}
            </Button>
            <Button onClick={() => setSheetSide("SELL")} size="lg" variant="sell">
              Sell {market.baseAsset}
            </Button>
          </div>
          <Sheet onClose={() => setSheetSide(null)} open={sheetSide !== null} title={`Trade ${pairLabel(symbol, market)}`}>
            <OrderTicket initialSide={sheetSide ?? undefined} market={market} onPlaced={() => setSheetSide(null)} pricePick={pricePick} symbol={symbol} />
          </Sheet>
        </>
      )}

      <AccountTabs symbol={symbol} />
      {layout === "narrow" ? <div aria-hidden className="h-16" /> : null}
    </div>
  );
}

function TicketPanel({ symbol, market, pricePick }: Readonly<{ symbol: string; market: MarketView; pricePick: PricePick | null }>) {
  return (
    <aside aria-label="Place an order" className="panel min-h-0 overflow-y-auto rounded-lg p-4">
      <OrderTicket market={market} pricePick={pricePick} symbol={symbol} />
    </aside>
  );
}

function ViewSwitcher({ symbol, book, tape, className }: Readonly<{ symbol: string; book: React.ReactNode; tape: React.ReactNode; className?: string }>) {
  const [view, setView] = useLocalState<"chart" | "book" | "trades">("helium.trade.view", "chart");
  return (
    <div className={cn("flex min-h-0 flex-col gap-2", className)}>
      <SegmentedControl
        className="w-full sm:w-auto sm:self-start"
        label="Show"
        onChange={setView}
        options={[
          { value: "chart", label: "Chart" },
          { value: "book", label: "Order book" },
          { value: "trades", label: "Trades" }
        ]}
        size="sm"
        value={view}
      />
      {view === "chart" ? (
        <ChartPanel className="min-h-0 flex-1" symbol={symbol} />
      ) : (
        <div className="panel min-h-0 flex-1 overflow-hidden rounded-lg pt-3">{view === "book" ? book : tape}</div>
      )}
    </div>
  );
}

function AccountTabs({ symbol }: Readonly<{ symbol: string }>) {
  const [thisPairOnly, setThisPairOnly] = useLocalState("helium.trade.thisPairOnly", false);
  const openOrders = useQuery({ queryKey: queryKeys.openOrders, queryFn: heliumApi.openOrders });
  const market = thisPairOnly ? symbol : undefined;
  const openCount = (openOrders.data ?? []).filter((order) => OPEN_STATUSES.includes(order.status) && (!market || order.marketSymbol === market)).length;

  return (
    <section aria-label="Your orders and balances" className="panel relative rounded-lg px-4 pb-4 pt-1">
      <Switch
        checked={thisPairOnly}
        className="absolute right-4 top-2.5 z-[1] hidden items-center gap-3 sm:flex"
        label={<span className="text-xs text-mist">This pair only</span>}
        onCheckedChange={setThisPairOnly}
      />
      <Tabs
        label="Your orders and balances"
        listClassName="sm:pr-40"
        tabs={[
          {
            value: "open",
            label: "Open orders",
            badge: openCount ? <span className="num rounded-full bg-white/[0.08] px-1.5 text-[0.6875rem] text-pearl">{openCount}</span> : null,
            content: <OpenOrdersTable compact market={market} />
          },
          { value: "orders", label: "Order history", content: <OrderHistoryTable compact market={market} /> },
          { value: "trades", label: "Trade history", content: <TradeHistoryTable compact market={market} /> },
          { value: "balances", label: "Balances", content: <BalancesTable compact /> }
        ]}
      />
    </section>
  );
}

function PanelTitle({ children, className }: Readonly<{ children: React.ReactNode; className?: string }>) {
  return <h2 className={cn("px-3 pb-2 pt-2.5 text-xs font-medium text-pearl", className)}>{children}</h2>;
}

function TerminalSkeleton() {
  return (
    <div aria-busy="true" className="space-y-2" role="status">
      <Skeleton className="h-16 rounded-lg" />
      <div className="grid gap-2 lg:h-[calc(100dvh-10.5rem)] lg:grid-cols-[minmax(0,1fr)_20rem] xl:grid-cols-[minmax(0,1fr)_17.5rem_20rem]">
        <Skeleton className="h-[420px] rounded-lg lg:h-full" />
        <Skeleton className="hidden h-full rounded-lg xl:block" />
        <Skeleton className="hidden h-full rounded-lg lg:block" />
      </div>
      <span className="sr-only">Loading the trading terminal</span>
    </div>
  );
}
