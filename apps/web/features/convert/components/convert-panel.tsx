"use client";

import { Badge, statusTone } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Dialog } from "@/components/ui/dialog";
import { Notice } from "@/components/ui/notice";
import { Select } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { MetricRow } from "@/components/ui/stat";
import { EmptyState, ErrorState, LoadingState } from "@/components/ui/state";
import { toast } from "@/components/ui/toast";
import { useLiveTicker, useMarkets } from "@/features/market-data/hooks";
import { parseDecimal, protectionPrice, toFixedDown } from "@/features/trading/order-math";
import { heliumApi } from "@/lib/api/client";
import { errorMessage } from "@/lib/api/errors";
import type { MarketView, PlaceOrderBody } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { cn } from "@/lib/utils/cn";
import { formatAmount, formatPrice, humanize, shortDate } from "@/lib/utils/format";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowDownUp } from "lucide-react";
import { useEffect, useMemo, useState } from "react";

const QUOTE = "USDT";
/** Market buys may fill up to this far above the best ask; anything beyond is cancelled. */
const SLIPPAGE_PERCENT = 1;
/** Fee assumed until the preview returns the real rate, so the first estimate never overspends. */
const FALLBACK_FEE_RATE = 0.002;

function useDebounced<T>(value: T, delayMs: number) {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const timer = window.setTimeout(() => setDebounced(value), delayMs);
    return () => window.clearTimeout(timer);
  }, [value, delayMs]);
  return debounced;
}

export function ConvertPanel() {
  const markets = useMarkets();
  const usdtMarkets = useMemo(() => (markets.data ?? []).filter((market) => market.quoteAsset === QUOTE && market.enabled), [markets.data]);

  if (markets.isLoading) return <LoadingState label="Loading markets" rows={4} />;
  if (markets.isError) return <ErrorState error={markets.error} onRetry={() => void markets.refetch()} title="Markets didn't load" />;
  if (!usdtMarkets.length) return <EmptyState detail="Conversions need at least one USDT market that is open for trading." title="Nothing to convert right now" />;
  return <Converter markets={usdtMarkets} />;
}

function Converter({ markets }: Readonly<{ markets: MarketView[] }>) {
  const queryClient = useQueryClient();
  const [from, setFrom] = useState<string>(QUOTE);
  const [to, setTo] = useState<string>(markets[0].baseAsset);
  const [amount, setAmount] = useState("");
  const [confirming, setConfirming] = useState(false);
  const assets = [QUOTE, ...markets.map((market) => market.baseAsset)];

  const side = from === QUOTE ? "BUY" : "SELL";
  const base = side === "BUY" ? to : from;
  const market = markets.find((item) => item.baseAsset === base) ?? markets[0];
  const ticker = useLiveTicker(market.symbol);
  const bestBid = ticker.data?.bestBid ?? null;
  const bestAsk = ticker.data?.bestAsk ?? null;
  const balances = useQuery({ queryKey: queryKeys.balances, queryFn: heliumApi.balances });
  const available = balances.data?.find((balance) => balance.asset === from)?.available ?? 0;

  const entered = parseDecimal(amount);
  const protection = side === "BUY" ? protectionPrice(bestAsk, SLIPPAGE_PERCENT, market.priceScale) : "";
  const [feeRate, setFeeRate] = useState(FALLBACK_FEE_RATE);
  const quantity = useMemo(() => {
    if (!entered) return "";
    if (side === "SELL") return toFixedDown(entered, market.quantityScale);
    const cap = Number(protection);
    if (!cap) return "";
    return toFixedDown(entered / (cap * (1 + feeRate)), market.quantityScale);
  }, [entered, side, market.quantityScale, protection, feeRate]);

  const debouncedQuantity = useDebounced(quantity, 300);
  const debouncedProtection = useDebounced(protection, 300);
  const preview = useQuery({
    queryKey: queryKeys.orderPreview(market.symbol, side, "MARKET", debouncedQuantity, debouncedProtection),
    queryFn: () =>
      heliumApi.orderPreview({
        market: market.symbol,
        side,
        type: "MARKET",
        timeInForce: "IOC",
        quantity: debouncedQuantity,
        price: side === "BUY" ? debouncedProtection : undefined
      }),
    enabled: Boolean(debouncedQuantity) && (side === "SELL" || Boolean(debouncedProtection)),
    retry: false,
    staleTime: 5_000
  });
  useEffect(() => {
    if (preview.data?.feeRate !== undefined) setFeeRate(preview.data.feeRate);
  }, [preview.data?.feeRate]);

  const reference = side === "BUY" ? bestAsk : bestBid;
  const qty = Number(quantity) || 0;
  const fee = preview.data?.estimatedFee ?? (reference ? qty * reference * feeRate : 0);
  const feeAsset = preview.data?.feeAsset ?? QUOTE;
  const receive = side === "BUY" ? qty : reference ? qty * reference - (feeAsset === QUOTE ? fee : 0) : 0;
  const maxSpend = side === "BUY" ? (preview.data?.reserveAmount ?? (Number(protection) ? qty * Number(protection) * (1 + feeRate) : 0)) : qty;

  let error: string | undefined;
  if (amount.trim() && (entered === null || entered <= 0)) error = "Enter a positive number.";
  else if (!reference && entered) error = side === "BUY" ? `No one is selling ${base} right now.` : `No one is buying ${base} right now.`;
  else if (entered && balances.data && entered > available + 1e-12) error = `You have ${formatAmount(available)} ${from} available.`;
  else if (entered && !qty) error = `That's less than the smallest ${base} amount the market accepts.`;
  else if (qty && qty < market.minOrderQuantity) error = `The minimum is ${market.minOrderQuantity} ${base}.`;
  else if (qty && reference && qty * reference < market.minNotional) error = `Convert at least ${market.minNotional} ${QUOTE} worth.`;
  else if (side === "BUY" && preview.data && preview.data.reserveAmount > available + 1e-12) error = `Including fees this needs ${formatAmount(preview.data.reserveAmount, 2)} ${QUOTE}. Lower the amount a little.`;
  const ready = Boolean(qty) && !error && Boolean(reference);

  const place = useMutation({
    mutationFn: () => {
      const body: PlaceOrderBody = { clientOrderId: crypto.randomUUID(), market: market.symbol, side, type: "MARKET", timeInForce: "IOC", quantity };
      if (side === "BUY") body.price = protection;
      return heliumApi.placeOrder(body);
    },
    onSuccess: () => {
      setConfirming(false);
      setAmount("");
      toast(`Converted ${from} to ${to}`, "success");
      for (const key of [queryKeys.balances, queryKeys.orderHistory, queryKeys.trades, queryKeys.dashboard]) {
        void queryClient.invalidateQueries({ queryKey: key });
      }
    }
  });

  const pick = (which: "from" | "to", asset: string) => {
    setAmount("");
    place.reset();
    if (which === "from") {
      setFrom(asset);
      if (asset === QUOTE) setTo(to === QUOTE ? markets[0].baseAsset : to);
      else setTo(QUOTE);
    } else {
      setTo(asset);
      if (asset === QUOTE) setFrom(from === QUOTE ? markets[0].baseAsset : from);
      else setFrom(QUOTE);
    }
  };
  const swap = () => {
    setFrom(to);
    setTo(from);
    setAmount("");
    place.reset();
  };

  const assetOptions = assets.map((asset) => ({ value: asset, label: asset }));
  const receiveDigits = side === "BUY" ? market.quantityScale : 2;

  return (
    <div className="grid gap-5 lg:grid-cols-[minmax(0,520px)_minmax(0,1fr)]">
      <Card>
        <div className="space-y-2 p-4 sm:p-5">
          <div className="well rounded-lg p-4">
            <div className="flex items-center justify-between text-xs text-mist">
              <label htmlFor="convert-amount">From</label>
              <span>
                Available <span className="num text-pearl/90">{balances.isLoading ? "…" : `${formatAmount(available)} ${from}`}</span>
                <button className="ml-2 font-medium text-ion hover:underline disabled:opacity-40" disabled={!available} onClick={() => setAmount(String(available))} type="button">
                  Max
                </button>
              </span>
            </div>
            <div className="mt-2 flex items-center gap-3">
              <input
                aria-describedby={error ? "convert-error" : undefined}
                aria-invalid={Boolean(error) || undefined}
                autoComplete="off"
                className="num min-w-0 flex-1 bg-transparent text-2xl font-semibold text-pearl outline-none placeholder:text-mist/40"
                id="convert-amount"
                inputMode="decimal"
                onChange={(event) => setAmount(event.target.value)}
                placeholder="0.00"
                value={amount}
              />
              <Select className="w-28 shrink-0" label="Convert from" onValueChange={(value) => pick("from", value)} options={assetOptions} value={from} />
            </div>
          </div>

          <div className="relative z-[1] -my-1 flex justify-center">
            <Button aria-label="Swap assets" className="rounded-full border border-border bg-[hsl(var(--card))]" onClick={swap} size="icon" variant="secondary">
              <ArrowDownUp aria-hidden />
            </Button>
          </div>

          <div className="well rounded-lg p-4">
            <p className="text-xs text-mist">To (estimated)</p>
            <div className="mt-2 flex items-center gap-3">
              <p aria-live="polite" className={cn("num min-w-0 flex-1 truncate text-2xl font-semibold", receive > 0 ? "text-pearl" : "text-mist")}>
                {receive > 0 ? formatAmount(receive, receiveDigits) : "0.00"}
              </p>
              <Select className="w-28 shrink-0" label="Convert to" onValueChange={(value) => pick("to", value)} options={assetOptions} value={to} />
            </div>
          </div>

          {error ? (
            <p className="px-1 pt-1 text-xs text-sell" id="convert-error" role="alert">
              {error}
            </p>
          ) : null}

          <div className="space-y-0.5 px-1 pt-3">
            <MetricRow label="Rate" value={reference ? `1 ${base} ≈ ${formatPrice(reference)} ${QUOTE}` : ticker.isLoading ? <Skeleton className="h-4 w-32" /> : "—"} />
            <MetricRow label={preview.data ? `Fee (${(preview.data.feeRate * 100).toFixed(3).replace(/0+$/, "").replace(/\.$/, "")}%)` : "Fee"} value={qty ? `${formatAmount(fee, 6)} ${feeAsset}` : "—"} />
            {side === "BUY" ? <MetricRow label="You spend at most" value={qty ? `${formatAmount(maxSpend, 2)} ${QUOTE}` : "—"} /> : null}
          </div>

          <Button className="mt-3 w-full" disabled={!ready || preview.isFetching} onClick={() => setConfirming(true)} size="lg">
            {preview.isFetching && qty ? "Getting a quote…" : `Convert ${from} to ${to}`}
          </Button>
          {preview.isError && qty ? <Notice tone="warning">{errorMessage(preview.error)}</Notice> : null}
        </div>
      </Card>

      <div className="space-y-5">
        <Card>
          <CardHeader>
            <CardTitle>How conversion works</CardTitle>
          </CardHeader>
          <ul className="space-y-2.5 p-4 text-sm text-pearl/90">
            <li>Each conversion is a market order on the asset&apos;s USDT market, so you get the best price on the book.</li>
            <li>
              Buys never fill more than {SLIPPAGE_PERCENT}% above the price shown. Any part that can&apos;t fill within that is cancelled and its funds stay in your
              wallet.
            </li>
            <li>The usual trading fee applies. There is no extra charge for converting.</li>
          </ul>
        </Card>
        <RecentConversions />
      </div>

      <Dialog
        description="Market orders fill straight away and can't be undone."
        footer={
          <>
            <Button onClick={() => setConfirming(false)} variant="ghost">
              Cancel
            </Button>
            <Button disabled={place.isPending} onClick={() => place.mutate()}>
              {place.isPending ? "Converting…" : "Confirm"}
            </Button>
          </>
        }
        onClose={() => setConfirming(false)}
        open={confirming}
        size="sm"
        title={`Convert ${from} to ${to}?`}
      >
        <div className="well rounded-md px-4 py-3">
          <MetricRow label="You give" value={side === "BUY" ? `up to ${formatAmount(maxSpend, 2)} ${QUOTE}` : `${formatAmount(qty)} ${from}`} />
          <MetricRow emphasis label="You get about" value={`${formatAmount(receive, receiveDigits)} ${to}`} />
          <MetricRow label="Rate" value={reference ? `${formatPrice(reference)} ${QUOTE}` : "—"} />
        </div>
        {place.isError ? <Notice className="mt-3" tone="danger">{errorMessage(place.error)}</Notice> : null}
      </Dialog>
    </div>
  );
}

function RecentConversions() {
  const query = useQuery({ queryKey: queryKeys.orderHistory, queryFn: heliumApi.orderHistory });
  const rows = (query.data ?? [])
    .filter((order) => order.orderType === "MARKET")
    .sort((left, right) => Date.parse(right.createdAt) - Date.parse(left.createdAt))
    .slice(0, 6);
  return (
    <Card>
      <CardHeader>
        <CardTitle>Recent conversions</CardTitle>
        <CardDescription>Your latest market orders.</CardDescription>
      </CardHeader>
      {query.isLoading ? (
        <LoadingState className="border-0 bg-transparent shadow-none" label="Loading conversions" rows={2} />
      ) : query.isError ? (
        <div className="p-4">
          <ErrorState error={query.error} onRetry={() => void query.refetch()} title="Recent conversions didn't load" />
        </div>
      ) : !rows.length ? (
        <EmptyState detail="Conversions you make are listed here." framed={false} title="No conversions yet" />
      ) : (
        <ul className="divide-y divide-border/50">
          {rows.map((order) => {
            const baseAsset = order.marketSymbol.replace(/USDT$/, "");
            const [give, get] = order.side === "BUY" ? [QUOTE, baseAsset] : [baseAsset, QUOTE];
            return (
              <li className="flex items-center gap-3 px-4 py-3" key={order.id}>
                <div className="min-w-0 flex-1">
                  <p className="text-sm font-medium text-pearl">
                    {give} → {get}
                  </p>
                  <p className="num text-xs text-mist">
                    {formatAmount(order.filledQuantity)} {baseAsset}
                    {order.averageExecutionPrice ? ` at ${formatPrice(order.averageExecutionPrice)}` : ""} · {shortDate(order.createdAt)}
                  </p>
                </div>
                <Badge tone={statusTone(order.status)}>{humanize(order.status)}</Badge>
              </li>
            );
          })}
        </ul>
      )}
    </Card>
  );
}
