"use client";

import { ScrollRegion } from "@/components/ui/scroll-region";
import { allocationSlices } from "@/features/dashboard/allocation";
import { AssetMark } from "@/components/ui/asset-mark";
import { Badge, statusTone } from "@/components/ui/badge";
import { Button, ButtonLink } from "@/components/ui/button";
import { Card, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Search } from "@/components/ui/search";
import { Skeleton } from "@/components/ui/skeleton";
import { PriceChange, Sparkline, Stat } from "@/components/ui/stat";
import { EmptyState, ErrorState } from "@/components/ui/state";
import { DataTable } from "@/components/ui/table";
import { Tooltip } from "@/components/ui/tooltip";
import { changePercent, pairLabel, useTickers } from "@/features/market-data/hooks";
import { OPEN_STATUSES, OpenOrdersTable, TradeHistoryTable } from "@/features/trading/components/trading-panels";
import { heliumApi } from "@/lib/api/client";
import type { ActivityItem, DashboardMarketCard, DashboardResponse, DepositRecord, PortfolioAsset, TickerResponse, WithdrawalRecord } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { cn } from "@/lib/utils/cn";
import { formatAmount, formatPrice, formatUsd, humanize, shortDate } from "@/lib/utils/format";
import { useTradingStream } from "@/lib/ws/trading-stream";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  ArrowDownToLine,
  ArrowUpFromLine,
  Bell,
  CandlestickChart,
  Pin,
  PinOff,
  Plus,
  ShieldCheck,
  Wallet,
  X,
  type LucideIcon
} from "lucide-react";
import Link from "next/link";
import { useCallback, useMemo, useState } from "react";

const PENDING_WITHDRAWAL_STATUSES = new Set([
  "REQUESTED",
  "APPROVED",
  "WAITING_SIGNER",
  "SIGNED",
  "WAITING_BROADCAST",
  "BROADCASTING",
  "BROADCASTED",
  "CONFIRMING",
  "PENDING_CONFIRMATIONS"
]);
const PENDING_DEPOSIT_STATUSES = new Set(["DETECTED", "CONFIRMED"]);

export function ExchangeDashboard() {
  const queryClient = useQueryClient();
  const dashboardQuery = useQuery({ queryKey: queryKeys.dashboard, queryFn: heliumApi.dashboard, refetchInterval: 30_000 });
  const ordersQuery = useQuery({ queryKey: queryKeys.openOrders, queryFn: heliumApi.openOrders });

  const refreshDashboard = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: queryKeys.dashboard, exact: true });
  }, [queryClient]);

  useTradingStream((event) => {
    if (event.type === "heartbeat" || event.type === "connected") return;
    refreshDashboard();
    for (const key of [queryKeys.openOrders, queryKeys.orderHistory, queryKeys.trades, queryKeys.balances]) {
      void queryClient.invalidateQueries({ queryKey: key });
    }
  });

  const liveSymbols = useMemo(() => {
    if (!dashboardQuery.data) return [];
    const unique = new Set<string>();
    for (const item of dashboardQuery.data.watchlist) unique.add(item.marketSymbol);
    for (const market of dashboardQuery.data.markets) unique.add(market.marketSymbol);
    return [...unique];
  }, [dashboardQuery.data]);
  const liveTickers = useTickers(liveSymbols, 15_000);

  if (dashboardQuery.isLoading) return <DashboardSkeleton />;
  if (dashboardQuery.isError || !dashboardQuery.data) {
    return <ErrorState error={dashboardQuery.error} onRetry={() => void dashboardQuery.refetch()} title="Your overview didn't load" />;
  }
  const dashboard = dashboardQuery.data;
  const openOrderCount = (ordersQuery.data ?? []).filter((order) => OPEN_STATUSES.includes(order.status)).length;

  return (
    <div className="space-y-5">
      <PortfolioHero dashboard={dashboard} openOrders={ordersQuery.data ? openOrderCount : null} />

      <section className="grid gap-5 xl:grid-cols-[minmax(0,1fr)_380px]">
        <HoldingsCard assets={dashboard.portfolio.assets} />
        <WatchlistCard dashboard={dashboard} liveTickers={liveTickers.bySymbol} />
      </section>

      <MarketsStrip liveTickers={liveTickers.bySymbol} markets={dashboard.markets} />

      <section className="grid gap-5 xl:grid-cols-[minmax(0,1fr)_380px]">
        <Card>
          <CardHeader actions={<ButtonLink href="/orders/open" size="sm" variant="ghost">View all</ButtonLink>}>
            <CardTitle>Open orders</CardTitle>
          </CardHeader>
          <OpenOrdersTable compact />
        </Card>
        <ActivityCard activity={dashboard.activity} />
      </section>

      <section className="grid gap-5 xl:grid-cols-[minmax(0,1fr)_380px]">
        <Card>
          <CardHeader actions={<ButtonLink href="/trades/history" size="sm" variant="ghost">View all</ButtonLink>}>
            <CardTitle>Recent fills</CardTitle>
          </CardHeader>
          <TradeHistoryTable compact />
        </Card>
        <TransfersCard />
      </section>
    </div>
  );
}

/* ---- Portfolio hero ------------------------------------------------------ */

function PortfolioHero({ dashboard, openOrders }: Readonly<{ dashboard: DashboardResponse; openOrders: number | null }>) {
  const { portfolio, exchangeStatus } = dashboard;
  const dailyUp = portfolio.dailyChange > 0;
  const dailyDown = portfolio.dailyChange < 0;
  return (
    <section className="panel-raised grid overflow-hidden rounded-xl lg:grid-cols-[minmax(0,1.15fr)_minmax(0,1fr)]">
      <div className="flex flex-col justify-between gap-6 p-5 sm:p-6">
        <div>
          <p className="text-sm text-mist">Estimated portfolio value</p>
          <p className="num mt-2 text-display-md text-pearl sm:text-display-lg">{formatUsd(portfolio.totalValue)}</p>
          <div className="mt-3 flex flex-wrap items-center gap-x-3 gap-y-1 text-sm">
            <PriceChange value={portfolio.dailyChangePercent} variant="pill" />
            <span className={cn("num", dailyUp && "text-buy", dailyDown && "text-sell", !dailyUp && !dailyDown && "text-mist")}>
              {dailyUp ? "+" : ""}
              {formatUsd(portfolio.dailyChange)}
            </span>
            <span className="text-mist">in the last 24 hours</span>
          </div>
        </div>

        <div className="flex flex-wrap gap-2">
          <ButtonLink href="/wallet/deposit">
            <ArrowDownToLine aria-hidden />
            Deposit
          </ButtonLink>
          <ButtonLink href="/trade" variant="secondary">
            <CandlestickChart aria-hidden />
            Trade
          </ButtonLink>
          <ButtonLink href="/wallet/withdraw" variant="ghost">
            <ArrowUpFromLine aria-hidden />
            Withdraw
          </ButtonLink>
        </div>

        <div className="grid grid-cols-3 gap-4 border-t border-border/70 pt-4">
          <Stat label="Assets" size="sm" value={portfolio.assetCount} />
          <Stat label="Open orders" size="sm" value={openOrders ?? "—"} />
          <Stat
            label="Market data"
            size="sm"
            value={
              <span className="inline-flex items-center gap-1.5">
                <span aria-hidden className={cn("h-1.5 w-1.5 rounded-full", exchangeStatus.connected ? "bg-buy" : "bg-warning")} />
                {exchangeStatus.connected ? "Live" : "Reconnecting"}
              </span>
            }
            detail={exchangeStatus.lastSynchronization ? `Synced ${shortDate(exchangeStatus.lastSynchronization)}` : undefined}
          />
        </div>
      </div>
      <AllocationPanel assets={portfolio.assets} />
    </section>
  );
}

function AllocationPanel({ assets }: Readonly<{ assets: PortfolioAsset[] }>) {
  const slices = allocationSlices(assets);
  return (
    <div className="border-t border-border/70 p-5 sm:p-6 lg:border-l lg:border-t-0">
      <h2 className="text-sm font-semibold text-pearl">Allocation</h2>
      {!slices.length ? (
        <p className="mt-3 text-sm text-mist">Allocation appears once you hold an asset with a USDT price.</p>
      ) : (
        <>
          <div aria-hidden className="mt-4 flex h-2.5 gap-0.5 overflow-hidden rounded-full">
            {slices.map((slice) => (
              <Tooltip label={`${slice.asset} ${slice.percent.toFixed(1)}%`} key={slice.asset}>
                <span className="h-full first:rounded-l-full last:rounded-r-full" style={{ width: `${Math.max(slice.percent, 0.8)}%`, background: slice.color }} />
              </Tooltip>
            ))}
          </div>
          <table className="mt-4 w-full text-sm">
            <caption className="sr-only">Portfolio allocation</caption>
            <thead className="sr-only">
              <tr>
                <th scope="col">Asset</th>
                <th scope="col">Value</th>
                <th scope="col">Share</th>
              </tr>
            </thead>
            <tbody>
              {slices.map((slice) => (
                <tr className="border-b border-border/40 last:border-0" key={slice.asset}>
                  <th className="py-2 text-left font-medium text-pearl" scope="row">
                    <span className="inline-flex items-center gap-2.5">
                      <span aria-hidden className="h-2.5 w-2.5 rounded-[3px]" style={{ background: slice.color }} />
                      {slice.asset}
                    </span>
                  </th>
                  <td className="num py-2 text-right text-mist">{formatUsd(slice.value)}</td>
                  <td className="num w-20 py-2 text-right text-pearl">{slice.percent.toFixed(1)}%</td>
                </tr>
              ))}
            </tbody>
          </table>
        </>
      )}
    </div>
  );
}

/* ---- Holdings ------------------------------------------------------------ */

function HoldingsCard({ assets }: Readonly<{ assets: PortfolioAsset[] }>) {
  const rows = [...assets].sort((left, right) => (right.marketValue ?? 0) - (left.marketValue ?? 0));
  return (
    <Card>
      <CardHeader actions={<ButtonLink href="/wallet" size="sm" variant="ghost">Wallet</ButtonLink>}>
        <CardTitle>Holdings</CardTitle>
      </CardHeader>
      {!rows.length ? (
        <EmptyState
          action={<ButtonLink href="/wallet/deposit">Deposit funds</ButtonLink>}
          detail="Your assets and their value show up here after your first deposit is credited."
          framed={false}
          title="Nothing here yet"
        />
      ) : (
        <DataTable
          caption="Holdings"
          columns={[
            "Asset",
            { label: "Amount", align: "right" },
            { label: "Price", align: "right" },
            { label: "24h", align: "right" },
            { label: "Value", align: "right" },
            { label: <abbr className="no-underline" title="Unrealised profit and loss">P&L</abbr>, align: "right" }
          ]}
          framed={false}
          minWidth={620}
          rowKey={(index) => rows[index].asset}
          rows={rows.map((asset) => [
            <span className="flex items-center gap-3" key="asset">
              <AssetMark asset={asset.asset} />
              <span>
                <span className="block font-medium text-pearl">{asset.asset}</span>
                {asset.locked > 0 ? <span className="block text-xs text-mist">{formatAmount(asset.locked, asset.asset === "USDT" ? 2 : 6)} in orders</span> : null}
              </span>
            </span>,
            formatAmount(asset.total),
            asset.currentPrice === null ? <span className="text-mist">—</span> : formatUsd(asset.currentPrice, asset.currentPrice < 1 ? 6 : 2),
            <PriceChange key="change" value={asset.priceChangePercent24h} />,
            <span className="font-medium text-pearl" key="value">
              {formatUsd(asset.marketValue)}
            </span>,
            <SignedUsd key="pnl" value={asset.unrealizedPnl} />
          ])}
        />
      )}
    </Card>
  );
}

function SignedUsd({ value }: Readonly<{ value: number | null }>) {
  if (value === null) return <span className="text-mist">—</span>;
  return (
    <span className={cn(value > 0 && "text-buy", value < 0 && "text-sell", value === 0 && "text-mist")}>
      {value > 0 ? "+" : ""}
      {formatUsd(value)}
    </span>
  );
}

/* ---- Watchlist ----------------------------------------------------------- */

function WatchlistCard({ dashboard, liveTickers }: Readonly<{ dashboard: DashboardResponse; liveTickers: Map<string, TickerResponse> }>) {
  const queryClient = useQueryClient();
  const [adding, setAdding] = useState(false);
  const [search, setSearch] = useState("");
  const watched = useMemo(() => new Set(dashboard.watchlist.map((item) => item.marketSymbol)), [dashboard.watchlist]);
  const onSuccess = () => {
    void queryClient.invalidateQueries({ queryKey: queryKeys.dashboard, exact: true });
    void queryClient.invalidateQueries({ queryKey: queryKeys.watchlist });
  };
  const upsert = useMutation({ mutationFn: heliumApi.upsertWatchlistItem, onSuccess });
  const remove = useMutation({ mutationFn: heliumApi.removeWatchlistItem, onSuccess });
  const candidates = dashboard.markets.filter(
    (market) => !watched.has(market.marketSymbol) && `${market.marketSymbol} ${market.baseAsset}`.toLowerCase().includes(search.trim().toLowerCase())
  );
  const items = [...dashboard.watchlist].sort((left, right) => Number(right.pinned) - Number(left.pinned) || left.sortOrder - right.sortOrder);

  return (
    <Card className="flex flex-col">
      <CardHeader
        actions={
          <Button aria-expanded={adding} onClick={() => setAdding((value) => !value)} size="sm" variant="ghost">
            {adding ? <X aria-hidden /> : <Plus aria-hidden />}
            {adding ? "Done" : "Add"}
          </Button>
        }
      >
        <CardTitle>Watchlist</CardTitle>
      </CardHeader>
      {adding ? (
        <div className="space-y-2 border-b border-border/70 p-3">
          <Search aria-label="Find a market" autoFocus onChange={(event) => setSearch(event.target.value)} placeholder="Find a market" value={search} />
          <ul className="max-h-48 overflow-y-auto">
            {candidates.map((market) => (
              <li key={market.marketSymbol}>
                <button
                  className="flex w-full items-center justify-between rounded-sm px-2 py-2 text-sm text-pearl transition hover:bg-white/[0.05] disabled:opacity-50"
                  disabled={upsert.isPending}
                  onClick={() => upsert.mutate({ marketSymbol: market.marketSymbol, pinned: false, sortOrder: dashboard.watchlist.length })}
                  type="button"
                >
                  {pairLabel(market.marketSymbol, market)}
                  <Plus aria-hidden className="h-4 w-4 text-mist" />
                </button>
              </li>
            ))}
            {!candidates.length ? <li className="px-2 py-2 text-sm text-mist">Every listed market is already on your watchlist.</li> : null}
          </ul>
        </div>
      ) : null}
      {!items.length ? (
        <EmptyState detail="Add the markets you check most so their prices are here when you sign in." framed={false} title="Your watchlist is empty" />
      ) : (
        <ul className="divide-y divide-border/50">
          {items.map((item) => {
            const live = liveTickers.get(item.marketSymbol.toUpperCase());
            const livePrice = live?.lastPrice ?? item.market?.currentPrice;
            const liveChange = live ? changePercent(live) : item.market?.priceChangePercent24h;
            return (
              <li className="group flex items-center gap-3 px-4 py-3" key={item.marketSymbol}>
                <Link className="flex min-w-0 flex-1 items-center gap-3 rounded-sm" href={`/trade?symbol=${item.marketSymbol}`}>
                  <span className="min-w-0 flex-1">
                    <span className="flex items-center gap-1.5 text-sm font-medium text-pearl">
                      {pairLabel(item.marketSymbol, item.market)}
                      {item.pinned ? <Pin aria-label="Pinned" className="h-3 w-3 text-mist" /> : null}
                    </span>
                    <span className="num mt-0.5 block text-xs text-mist">{formatPrice(livePrice)}</span>
                  </span>
                  <Sparkline className="h-7 w-16 shrink-0" values={item.market?.miniChart.slice(-36) ?? []} />
                  <PriceChange className="w-16 shrink-0 justify-end text-sm" value={liveChange} />
                </Link>
                <div className="flex shrink-0 gap-0.5 opacity-100 transition sm:opacity-0 sm:group-focus-within:opacity-100 sm:group-hover:opacity-100">
                  <Tooltip label={item.pinned ? "Unpin" : "Pin to top"}>
                    <Button
                      aria-label={item.pinned ? `Unpin ${item.marketSymbol}` : `Pin ${item.marketSymbol}`}
                      disabled={upsert.isPending}
                      onClick={() => upsert.mutate({ marketSymbol: item.marketSymbol, pinned: !item.pinned, sortOrder: item.sortOrder })}
                      size="icon"
                      variant="ghost"
                    >
                      {item.pinned ? <PinOff aria-hidden /> : <Pin aria-hidden />}
                    </Button>
                  </Tooltip>
                  <Tooltip label="Remove">
                    <Button aria-label={`Remove ${item.marketSymbol}`} disabled={remove.isPending} onClick={() => remove.mutate(item.marketSymbol)} size="icon" variant="ghost">
                      <X aria-hidden />
                    </Button>
                  </Tooltip>
                </div>
              </li>
            );
          })}
        </ul>
      )}
    </Card>
  );
}

/* ---- Markets strip ------------------------------------------------------- */

function MarketsStrip({ markets, liveTickers }: Readonly<{ markets: DashboardMarketCard[]; liveTickers: Map<string, TickerResponse> }>) {
  const shown = [...markets].sort((left, right) => (right.quoteVolume24h ?? 0) - (left.quoteVolume24h ?? 0)).slice(0, 4);
  if (!shown.length) return null;
  return (
    <section aria-labelledby="markets-heading">
      <div className="mb-3 flex items-end justify-between">
        <h2 className="text-sm font-semibold text-pearl" id="markets-heading">
          Most traded today
        </h2>
        <Link className="text-sm text-ion hover:underline" href="/markets">
          All markets
        </Link>
      </div>
      <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
        {shown.map((market) => {
          const live = liveTickers.get(market.marketSymbol.toUpperCase());
          const currentPrice = live?.lastPrice ?? market.currentPrice;
          const change = live ? changePercent(live) : market.priceChangePercent24h;
          const low24h = live?.lowPrice24h ?? market.lowPrice24h;
          const high24h = live?.highPrice24h ?? market.highPrice24h;
          return (
            <Link
              className="panel group block rounded-lg p-4 transition hover:border-mist/30 focus-visible:outline-offset-2"
              href={`/trade?symbol=${market.marketSymbol}`}
              key={market.marketSymbol}
            >
              <div className="flex items-start justify-between gap-3">
                <div className="flex items-center gap-2.5">
                  <AssetMark asset={market.baseAsset} className="h-7 w-7 text-[0.625rem]" />
                  <span className="text-sm font-medium text-pearl">{pairLabel(market.marketSymbol, market)}</span>
                </div>
                <PriceChange className="text-sm" value={change} />
              </div>
              <p className="num mt-3 text-lg font-semibold tracking-[-0.01em] text-pearl">{formatPrice(currentPrice)}</p>
              <Sparkline className="mt-2 h-10 w-full" values={market.miniChart} />
              <p className="num mt-2 flex justify-between text-xs text-mist">
                <span>L {formatPrice(low24h)}</span>
                <span>H {formatPrice(high24h)}</span>
              </p>
            </Link>
          );
        })}
      </div>
    </section>
  );
}

/* ---- Activity ------------------------------------------------------------ */

const CATEGORY_ICON: Record<string, LucideIcon> = { TRADING: CandlestickChart, WALLET: Wallet, SECURITY: ShieldCheck };

function ActivityCard({ activity }: Readonly<{ activity: ActivityItem[] }>) {
  return (
    <Card>
      <CardHeader>
        <CardTitle>Activity</CardTitle>
        <CardDescription>Orders, transfers and sign-ins on your account.</CardDescription>
      </CardHeader>
      {!activity.length ? (
        <EmptyState detail="Trades, transfers and security events will be listed here." framed={false} title="No activity yet" />
      ) : (
        <ScrollRegion as="ol" className="max-h-[22rem] divide-y divide-border/50 overflow-y-auto" label="Recent activity">
          {activity.slice(0, 12).map((item) => {
            const Icon = CATEGORY_ICON[item.category] ?? Bell;
            return (
              <li className="flex gap-3 px-4 py-3" key={item.id}>
                <span className="mt-0.5 grid h-7 w-7 shrink-0 place-items-center rounded-full border border-border bg-white/[0.03] text-mist">
                  <Icon aria-hidden className="h-3.5 w-3.5" />
                  <span className="sr-only">{humanize(item.category)}</span>
                </span>
                <div className="min-w-0 flex-1">
                  <div className="flex items-baseline justify-between gap-3">
                    <p className="truncate text-sm font-medium text-pearl">{humanize(item.eventType.replaceAll(".", "_"))}</p>
                    <time className="num shrink-0 text-xs text-mist" dateTime={item.occurredAt}>
                      {shortDate(item.occurredAt)}
                    </time>
                  </div>
                  <p className="mt-0.5 text-xs text-mist">{item.summary}</p>
                </div>
              </li>
            );
          })}
        </ScrollRegion>
      )}
    </Card>
  );
}

/* ---- Transfers in progress ---------------------------------------------- */

type Transfer = { id: string; direction: "in" | "out"; asset: string; amount: number; network: string; status: string; at: string };

function TransfersCard() {
  const deposits = useQuery({ queryKey: queryKeys.deposits, queryFn: heliumApi.deposits });
  const withdrawals = useQuery({ queryKey: queryKeys.withdrawals, queryFn: heliumApi.withdrawals });
  const transfers: Transfer[] = [
    ...(deposits.data ?? [])
      .filter((deposit: DepositRecord) => PENDING_DEPOSIT_STATUSES.has(String(deposit.status)))
      .map((deposit) => ({ id: deposit.id, direction: "in" as const, asset: deposit.asset, amount: deposit.amount, network: deposit.network, status: String(deposit.status), at: deposit.createdAt })),
    ...(withdrawals.data ?? [])
      .filter((withdrawal: WithdrawalRecord) => PENDING_WITHDRAWAL_STATUSES.has(String(withdrawal.status)))
      .map((withdrawal) => ({
        id: withdrawal.id,
        direction: "out" as const,
        asset: withdrawal.asset,
        amount: withdrawal.amount,
        network: withdrawal.network,
        status: String(withdrawal.status),
        at: withdrawal.createdAt
      }))
  ].sort((left, right) => Date.parse(right.at) - Date.parse(left.at));
  const loading = deposits.isLoading || withdrawals.isLoading;
  const failed = deposits.isError ? deposits : withdrawals.isError ? withdrawals : null;

  return (
    <Card>
      <CardHeader>
        <CardTitle>Transfers in progress</CardTitle>
        <CardDescription>Deposits waiting for confirmations and withdrawals on their way.</CardDescription>
      </CardHeader>
      {loading ? (
        <div className="space-y-2 p-4">
          <Skeleton className="h-10 w-full" />
          <Skeleton className="h-10 w-full" />
        </div>
      ) : failed ? (
        <div className="p-4">
          <ErrorState error={failed.error} onRetry={() => void failed.refetch()} title="Transfers didn't load" />
        </div>
      ) : !transfers.length ? (
        <EmptyState detail="Nothing is moving right now." framed={false} title="No transfers in progress" />
      ) : (
        <ul className="divide-y divide-border/50">
          {transfers.slice(0, 6).map((transfer) => {
            const Icon = transfer.direction === "in" ? ArrowDownToLine : ArrowUpFromLine;
            return (
              <li className="flex items-center gap-3 px-4 py-3" key={`${transfer.direction}-${transfer.id}`}>
                <span className="grid h-7 w-7 shrink-0 place-items-center rounded-full border border-border bg-white/[0.03] text-mist">
                  <Icon aria-hidden className="h-3.5 w-3.5" />
                </span>
                <div className="min-w-0 flex-1">
                  <p className="num text-sm text-pearl">
                    {transfer.direction === "in" ? "Deposit" : "Withdrawal"} · {formatAmount(transfer.amount)} {transfer.asset}
                  </p>
                  <p className="text-xs text-mist">
                    {transfer.network} network · {shortDate(transfer.at)}
                  </p>
                </div>
                <Badge tone={statusTone(transfer.status)}>{humanize(transfer.status)}</Badge>
              </li>
            );
          })}
        </ul>
      )}
    </Card>
  );
}

function DashboardSkeleton() {
  return (
    <div aria-busy="true" className="space-y-5" role="status">
      <div className="panel-raised grid gap-6 rounded-xl p-6 lg:grid-cols-2">
        <div className="space-y-4">
          <Skeleton className="h-4 w-40" />
          <Skeleton className="h-12 w-64" />
          <Skeleton className="h-5 w-52" />
        </div>
        <div className="space-y-3">
          <Skeleton className="h-3 w-full" />
          <Skeleton className="h-8 w-full" />
          <Skeleton className="h-8 w-full" />
        </div>
      </div>
      <div className="grid gap-5 xl:grid-cols-[minmax(0,1fr)_380px]">
        <Skeleton className="h-72 rounded-lg" />
        <Skeleton className="h-72 rounded-lg" />
      </div>
      <span className="sr-only">Loading your overview</span>
    </div>
  );
}
