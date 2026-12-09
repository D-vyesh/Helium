"use client";

import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { AmountInput } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { SegmentedControl } from "@/components/ui/segmented";
import { Select } from "@/components/ui/select";
import { MetricRow } from "@/components/ui/stat";
import { Switch } from "@/components/ui/switch";
import { toast } from "@/components/ui/toast";
import { Tooltip } from "@/components/ui/tooltip";
import { pairLabel, useLiveTicker } from "@/features/market-data/hooks";
import { heliumApi } from "@/lib/api/client";
import { errorMessage } from "@/lib/api/errors";
import type { MarketView, OrderSide, OrderType, TimeInForce } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { cn } from "@/lib/utils/cn";
import { isTypingTarget } from "@/lib/utils/dom";
import { formatAmount, formatPrice } from "@/lib/utils/format";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Info, Plus } from "lucide-react";
import Link from "next/link";
import { useEffect, useMemo, useRef, useState } from "react";
import { useLocalState, usePreferences } from "../hooks";
import {
  buildOrderBody,
  maxQuantity,
  orderShape,
  parseDecimal,
  protectionPrice,
  referencePrice,
  toFixedDown,
  validateTicket,
  type TicketErrors,
  type TicketInput,
  type TicketKind
} from "../order-math";

const KINDS: { value: TicketKind; label: string }[] = [
  { value: "limit", label: "Limit" },
  { value: "market", label: "Market" },
  { value: "stop", label: "Stop-limit" }
];

const TIF_OPTIONS: { value: TimeInForce; label: string }[] = [
  { value: "GTC", label: "Good till cancelled" },
  { value: "DAY", label: "Good for the day" },
  { value: "IOC", label: "Immediate or cancel" },
  { value: "FOK", label: "Fill or kill" }
];

const SLIPPAGE = [0.5, 1, 2] as const;
const PERCENTS = [0.25, 0.5, 0.75, 1] as const;

export type PricePick = { price: number; nonce: number };

export function OrderTicket({
  symbol,
  market,
  pricePick,
  initialSide,
  onPlaced,
  className
}: Readonly<{
  symbol: string;
  market: MarketView;
  pricePick?: PricePick | null;
  initialSide?: OrderSide;
  onPlaced?: () => void;
  className?: string;
}>) {
  const queryClient = useQueryClient();
  const preferences = usePreferences();
  const ticker = useLiveTicker(symbol);
  const balances = useQuery({ queryKey: queryKeys.balances, queryFn: heliumApi.balances });
  const [confirmOrders, setConfirmOrders] = useLocalState("helium.trade.confirmOrders", true);

  const [side, setSide] = useState<OrderSide>(initialSide ?? "BUY");
  const [kind, setKind] = useState<TicketKind>("limit");
  const [price, setPrice] = useState("");
  const [stopPrice, setStopPrice] = useState("");
  const [quantity, setQuantity] = useState("");
  const [totalDraft, setTotalDraft] = useState<string | null>(null);
  const [timeInForce, setTimeInForce] = useState<TimeInForce>("GTC");
  const [postOnly, setPostOnly] = useState(false);
  const [slippagePercent, setSlippagePercent] = useState<number>(1);
  const [showErrors, setShowErrors] = useState(false);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [dontAskAgain, setDontAskAgain] = useState(false);

  // Apply the user's saved defaults once they load.
  const defaultsApplied = useRef(false);
  useEffect(() => {
    if (defaultsApplied.current || !preferences.data) return;
    defaultsApplied.current = true;
    const defaults = preferences.data.orderDefaults ?? {};
    if (!initialSide && (defaults.side === "BUY" || defaults.side === "SELL")) setSide(defaults.side);
    if (defaults.type === "MARKET") setKind("market");
    if (defaults.type === "STOP_LIMIT") setKind("stop");
  }, [preferences.data, initialSide]);

  useEffect(() => {
    if (initialSide) setSide(initialSide);
  }, [initialSide]);

  // New market: clear the ticket, then seed the price with the last trade.
  const seeded = useRef<string | null>(null);
  useEffect(() => {
    setPrice("");
    setStopPrice("");
    setQuantity("");
    setShowErrors(false);
    seeded.current = null;
  }, [symbol]);
  useEffect(() => {
    if (seeded.current === symbol || !ticker.data?.lastPrice) return;
    seeded.current = symbol;
    setPrice((current) => current || toFixedDown(ticker.data!.lastPrice, market.priceScale));
  }, [symbol, ticker.data, market.priceScale]);

  // A price clicked in the order book fills the ticket.
  useEffect(() => {
    if (!pricePick) return;
    setPrice(toFixedDown(pricePick.price, market.priceScale));
    setKind((current) => (current === "market" ? "limit" : current));
  }, [pricePick, market.priceScale]);

  const input: TicketInput = { kind, side, price, stopPrice, quantity, timeInForce, postOnly, slippagePercent };
  const { type, timeInForce: effectiveTif } = orderShape(input);
  const bestBid = ticker.data?.bestBid || null;
  const bestAsk = ticker.data?.bestAsk || null;
  const reference = referencePrice(input, bestBid, bestAsk);
  const quantityNumber = parseDecimal(quantity);
  const value = quantityNumber && reference ? quantityNumber * reference : null;

  const spendAsset = side === "BUY" ? market.quoteAsset : market.baseAsset;
  const balance = balances.data?.find((item) => item.asset === spendAsset);
  const available = balance?.available ?? 0;

  // Server-side preview: fee and the exact amount that will be held.
  const previewPrice = kind === "market" ? (side === "BUY" ? protectionPrice(bestAsk, slippagePercent, market.priceScale) : undefined) : price.trim();
  const previewBody = useDebounced(
    quantityNumber && (kind === "market" || parseDecimal(price))
      ? { market: symbol, side, type, timeInForce: effectiveTif, quantity: quantity.trim(), price: previewPrice || undefined }
      : null,
    250
  );
  const preview = useQuery({
    queryKey: ["trading", "preview", previewBody],
    queryFn: () => heliumApi.orderPreview(previewBody!),
    enabled: Boolean(previewBody),
    retry: false,
    staleTime: 10_000
  });
  const feeRate = preview.data?.feeRate ?? 0;
  const fee = value !== null ? (kind === "market" || !preview.data ? value * feeRate : preview.data.estimatedFee) : null;
  const reserve = preview.data?.reserveAmount ?? null;

  const errors: TicketErrors = useMemo(
    () => validateTicket(input, market, { bestBid, bestAsk, available: balances.data ? available : null, reserve }),
    // input is rebuilt each render from the fields listed here
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [kind, side, price, stopPrice, quantity, timeInForce, postOnly, slippagePercent, market, bestBid, bestAsk, available, balances.data, reserve]
  );
  const valid = Object.keys(errors).length === 0;

  const place = useMutation({
    mutationFn: () => heliumApi.placeOrder(buildOrderBody(input, symbol, market, bestAsk, crypto.randomUUID())),
    onSuccess: () => {
      toast(`${side === "BUY" ? "Buy" : "Sell"} order placed`, "success");
      setConfirmOpen(false);
      setQuantity("");
      setTotalDraft(null);
      setShowErrors(false);
      for (const key of [queryKeys.openOrders, queryKeys.orderHistory, queryKeys.balances, queryKeys.trades, queryKeys.dashboardPortfolio]) {
        void queryClient.invalidateQueries({ queryKey: key });
      }
      onPlaced?.();
    },
    onError: (error) => toast(errorMessage(error), "danger")
  });

  const submit = () => {
    setShowErrors(true);
    if (!valid || place.isPending) return;
    if (confirmOrders) setConfirmOpen(true);
    else place.mutate();
  };
  const submitRef = useRef(submit);
  submitRef.current = submit;

  // Keyboard: B / S switch side, Ctrl/⌘ + Enter places the order.
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key === "Enter") {
        event.preventDefault();
        submitRef.current();
        return;
      }
      if (isTypingTarget(event.target) || event.metaKey || event.ctrlKey || event.altKey) return;
      const key = event.key.toLowerCase();
      if (key === "b") setSide("BUY");
      if (key === "s") setSide("SELL");
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, []);

  const fillPercent = (percent: number) => {
    const maxPrice = kind === "market" ? (side === "BUY" ? Number(protectionPrice(bestAsk, slippagePercent, market.priceScale)) || null : bestBid) : parseDecimal(price);
    const max = maxQuantity({ side, available, price: maxPrice, feeRate, quantityScale: market.quantityScale });
    setQuantity(toFixedDown(max * percent, market.quantityScale));
    setTotalDraft(null);
  };

  const computedTotal = value !== null && kind !== "market" ? toFixedDown(value, market.priceScale) : "";
  const onTotalChange = (next: string) => {
    setTotalDraft(next);
    const total = parseDecimal(next);
    const unit = parseDecimal(price);
    setQuantity(total && unit ? toFixedDown(total / unit, market.quantityScale) : "");
  };

  const base = market.baseAsset;
  const quote = market.quoteAsset;
  const shown = (key: keyof TicketErrors) => (showErrors ? errors[key] : undefined);
  const sideLabel = side === "BUY" ? "Buy" : "Sell";

  return (
    <div className={cn("flex flex-col gap-4", className)}>
      <SegmentedControl
        className="w-full"
        label="Order side"
        onChange={setSide}
        options={[
          { value: "BUY", label: "Buy", tone: "buy" },
          { value: "SELL", label: "Sell", tone: "sell" }
        ]}
        value={side}
      />

      <div aria-label="Order type" className="flex gap-4 border-b border-border/70" role="tablist">
        {KINDS.map((option) => (
          <button
            aria-selected={kind === option.value}
            className={cn(
              "relative -mb-px pb-2 text-sm font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
              kind === option.value ? "text-pearl" : "text-mist hover:text-pearl"
            )}
            key={option.value}
            onClick={() => setKind(option.value)}
            role="tab"
            type="button"
          >
            {option.label}
            {kind === option.value ? <span aria-hidden className="absolute inset-x-0 bottom-0 h-0.5 rounded-full bg-ion" /> : null}
          </button>
        ))}
      </div>

      <div className="flex items-center justify-between text-xs">
        <span className="text-mist">Available</span>
        <span className="flex items-center gap-1.5">
          <span className="num text-pearl">
            {balances.isLoading ? "…" : formatAmount(available, side === "BUY" ? 2 : market.quantityScale)} {spendAsset}
          </span>
          <Tooltip label={`Deposit ${spendAsset}`}>
            <Link aria-label={`Deposit ${spendAsset}`} className="grid h-5 w-5 place-items-center rounded-sm text-mist hover:bg-white/[0.06] hover:text-pearl" href="/wallet/deposit">
              <Plus aria-hidden className="h-3.5 w-3.5" />
            </Link>
          </Tooltip>
        </span>
      </div>

      <form
        className="flex flex-col gap-3"
        noValidate
        onSubmit={(event) => {
          event.preventDefault();
          submit();
        }}
      >
        {kind === "stop" ? (
          <TicketField error={shown("stopPrice")} hint={stopHint(side, stopPrice, ticker.data?.lastPrice)}>
            <AmountInput aria-label={`Trigger price in ${quote}`} invalid={Boolean(shown("stopPrice"))} leading="Trigger" onChange={(event) => setStopPrice(event.target.value)} placeholder="0.00" unit={quote} value={stopPrice} />
          </TicketField>
        ) : null}

        {kind !== "market" ? (
          <TicketField error={shown("price")}>
            <div className="relative">
              <AmountInput aria-label={`${kind === "stop" ? "Limit price" : "Price"} in ${quote}`} invalid={Boolean(shown("price"))} leading={kind === "stop" ? "Limit" : "Price"} onChange={(event) => setPrice(event.target.value)} placeholder="0.00" unit={quote} value={price} />
            </div>
            <div className="flex gap-1.5">
              <QuickPrice label="Last" onPick={() => ticker.data && setPrice(toFixedDown(ticker.data.lastPrice, market.priceScale))} />
              <QuickPrice label="Best bid" onPick={() => bestBid && setPrice(toFixedDown(bestBid, market.priceScale))} />
              <QuickPrice label="Best ask" onPick={() => bestAsk && setPrice(toFixedDown(bestAsk, market.priceScale))} />
            </div>
          </TicketField>
        ) : (
          <div className="well flex h-11 items-center justify-between rounded-md px-3 text-xs">
            <span className="text-mist">Price</span>
            <span className="text-pearl">
              Best available{" "}
              <span className="num text-mist">
                (≈ {formatPrice(side === "BUY" ? bestAsk : bestBid)} {quote})
              </span>
            </span>
          </div>
        )}

        <TicketField error={shown("quantity")}>
          <AmountInput
            aria-label={`Amount in ${base}`}
            invalid={Boolean(shown("quantity"))}
            leading="Amount"
            onChange={(event) => {
              setQuantity(event.target.value);
              setTotalDraft(null);
            }}
            placeholder="0.00"
            unit={base}
            value={quantity}
          />
          <div className="grid grid-cols-4 gap-1.5">
            {PERCENTS.map((percent) => (
              <button
                className="h-7 rounded-sm border border-border/70 text-xs text-mist transition-colors hover:border-ion/40 hover:text-pearl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:opacity-40"
                disabled={!available}
                key={percent}
                onClick={() => fillPercent(percent)}
                type="button"
              >
                {percent === 1 ? "Max" : `${percent * 100}%`}
              </button>
            ))}
          </div>
        </TicketField>

        {kind !== "market" ? (
          <AmountInput
            aria-label={`Total in ${quote}`}
            leading="Total"
            onBlur={() => setTotalDraft(null)}
            onChange={(event) => onTotalChange(event.target.value)}
            onFocus={() => setTotalDraft(computedTotal)}
            placeholder="0.00"
            unit={quote}
            value={totalDraft ?? computedTotal}
          />
        ) : side === "BUY" ? (
          <div className="flex items-center justify-between gap-3 text-xs">
            <span className="flex items-center gap-1 text-mist">
              Price protection
              <Tooltip label="The order won't fill above the best ask plus this margin. Anything left unfilled is cancelled.">
                <Info aria-label="About price protection" className="h-3.5 w-3.5" tabIndex={0} />
              </Tooltip>
            </span>
            <Select
              className="w-24"
              label="Price protection"
              onValueChange={(next) => setSlippagePercent(Number(next))}
              options={SLIPPAGE.map((option) => ({ value: String(option), label: `${option}%` }))}
              size="sm"
              value={String(slippagePercent)}
            />
          </div>
        ) : null}

        {kind !== "market" ? (
          <div className="space-y-3 rounded-md border border-border/60 p-3">
            <div className="flex items-center justify-between gap-3 text-xs">
              <span className="text-mist">Time in force</span>
              <Select
                className="w-44"
                label="Time in force"
                onValueChange={(next) => setTimeInForce(next as TimeInForce)}
                options={TIF_OPTIONS.map((option) => ({ ...option, disabled: kind === "limit" && postOnly && (option.value === "IOC" || option.value === "FOK") }))}
                size="sm"
                value={effectiveTif}
              />
            </div>
            {kind === "limit" ? (
              <Switch checked={postOnly} description="Only add liquidity. Cancelled if it would fill straight away." label="Post-only" onCheckedChange={setPostOnly} />
            ) : null}
          </div>
        ) : (
          <p className="text-xs leading-relaxed text-mist">Market orders fill straight away at the best prices on the book. Anything left unfilled is cancelled.</p>
        )}

        <div className="border-t border-border/60 pt-2">
          <MetricRow label={kind === "market" ? "Estimated value" : "Order value"} value={value !== null ? `${kind === "market" ? "≈ " : ""}${formatAmount(value, 2)} ${quote}` : "—"} />
          <MetricRow label={`Fee${feeRate ? ` (${formatAmount(feeRate * 100, 3)}%)` : ""}`} value={fee !== null && preview.data ? `≈ ${formatAmount(fee, 8)} ${preview.data.feeAsset}` : "—"} />
          <MetricRow
            emphasis
            label={
              <span className="inline-flex items-center gap-1">
                Funds held
                <Tooltip label="Set aside from your balance until the order fills or is cancelled. Unused funds are released.">
                  <Info aria-label="About funds held" className="h-3.5 w-3.5" tabIndex={0} />
                </Tooltip>
              </span>
            }
            value={reserve !== null && preview.data ? `${formatAmount(reserve, 8)} ${preview.data.reserveAsset}` : "—"}
          />
        </div>

        {showErrors && errors.form ? <Notice tone="danger">{errors.form}</Notice> : null}
        {preview.isError && quantityNumber ? <Notice tone="warning">{errorMessage(preview.error)}</Notice> : null}

        <Button className="w-full" disabled={place.isPending} size="lg" type="submit" variant={side === "BUY" ? "buy" : "sell"}>
          {place.isPending ? "Placing order…" : `${sideLabel} ${base}`}
        </Button>
        <p className="hidden text-center text-[0.6875rem] text-mist/70 lg:block">
          <kbd className="font-sans">B</kbd> / <kbd className="font-sans">S</kbd> switch side, <kbd className="font-sans">Ctrl</kbd> + <kbd className="font-sans">Enter</kbd> places the order
        </p>
      </form>

      <Dialog
        description={`${pairLabel(symbol, market)}, ${describeType(type, effectiveTif)}`}
        footer={
          <>
            <Button onClick={() => setConfirmOpen(false)} variant="secondary">
              Back
            </Button>
            <Button
              disabled={place.isPending}
              onClick={() => {
                if (dontAskAgain) setConfirmOrders(false);
                place.mutate();
              }}
              variant={side === "BUY" ? "buy" : "sell"}
            >
              {place.isPending ? "Placing…" : `Place ${sideLabel.toLowerCase()} order`}
            </Button>
          </>
        }
        onClose={() => setConfirmOpen(false)}
        open={confirmOpen}
        size="sm"
        title={`${sideLabel} ${quantity || "0"} ${base}`}
      >
        <div className="space-y-1">
          {kind === "stop" ? <MetricRow label="Trigger price" value={`${stopPrice} ${quote}`} /> : null}
          <MetricRow label={kind === "market" ? "Price" : "Limit price"} value={kind === "market" ? "Best available" : `${price} ${quote}`} />
          {kind === "market" && side === "BUY" ? <MetricRow label="Won't fill above" value={`${protectionPrice(bestAsk, slippagePercent, market.priceScale)} ${quote}`} /> : null}
          <MetricRow label="Amount" value={`${quantity} ${base}`} />
          <MetricRow label={kind === "market" ? "Estimated value" : "Order value"} value={value !== null ? `${formatAmount(value, 2)} ${quote}` : "—"} />
          <MetricRow label="Fee" value={fee !== null && preview.data ? `≈ ${formatAmount(fee, 8)} ${preview.data.feeAsset}` : "—"} />
          <MetricRow emphasis label="Funds held" value={reserve !== null && preview.data ? `${formatAmount(reserve, 8)} ${preview.data.reserveAsset}` : "—"} />
        </div>
        <label className="mt-4 flex cursor-pointer items-center gap-2 text-xs text-mist">
          <input checked={dontAskAgain} className="h-3.5 w-3.5 accent-[hsl(var(--ion))]" onChange={(event) => setDontAskAgain(event.target.checked)} type="checkbox" />
          Don&apos;t ask me to confirm again on this device
        </label>
      </Dialog>
    </div>
  );
}

function TicketField({ error, hint, children }: Readonly<{ error?: string; hint?: string | null; children: React.ReactNode }>) {
  return (
    <div className="space-y-1.5">
      {children}
      {error ? (
        <p className="text-xs text-sell" role="alert">
          {error}
        </p>
      ) : hint ? (
        <p className="text-xs text-mist">{hint}</p>
      ) : null}
    </div>
  );
}

function QuickPrice({ label, onPick }: Readonly<{ label: string; onPick: () => void }>) {
  return (
    <button className="rounded-sm px-1.5 py-0.5 text-[0.6875rem] text-mist transition-colors hover:bg-white/[0.05] hover:text-pearl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring" onClick={onPick} type="button">
      {label}
    </button>
  );
}

function stopHint(side: OrderSide, stop: string, last: number | undefined) {
  const value = parseDecimal(stop);
  if (!value) return "The limit order is placed once the last price reaches this trigger.";
  if (last && side === "BUY" && value <= last) return "This trigger is at or below the last price, so it may trigger straight away.";
  if (last && side === "SELL" && value >= last) return "This trigger is at or above the last price, so it may trigger straight away.";
  return `Places the limit order when the last price ${side === "BUY" ? "rises" : "falls"} to ${stop}.`;
}

function describeType(type: OrderType, tif: TimeInForce) {
  const names: Record<OrderType, string> = { LIMIT: "limit order", MARKET: "market order", STOP_LIMIT: "stop-limit order", POST_ONLY: "post-only limit order" };
  const tifNames: Record<TimeInForce, string> = { GTC: "good till cancelled", DAY: "good for the day", IOC: "immediate or cancel", FOK: "fill or kill" };
  return `${names[type]}, ${tifNames[tif]}`;
}

function useDebounced<T>(value: T, delayMs: number): T {
  const [debounced, setDebounced] = useState(value);
  const serialized = JSON.stringify(value);
  useEffect(() => {
    const id = window.setTimeout(() => setDebounced(JSON.parse(serialized) as T), delayMs);
    return () => window.clearTimeout(id);
  }, [serialized, delayMs]);
  return debounced;
}
