"use client";

import { Badge, statusTone } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { AmountInput, Field } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { EmptyState, ErrorState, LoadingState } from "@/components/ui/state";
import { MetricRow } from "@/components/ui/stat";
import { DataTable } from "@/components/ui/table";
import { toast } from "@/components/ui/toast";
import { pairLabel } from "@/features/market-data/hooks";
import { heliumApi } from "@/lib/api/client";
import { errorMessage } from "@/lib/api/errors";
import type { OrderType, OrderView, TradeRecord } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { cn } from "@/lib/utils/cn";
import { formatAmount, formatFixed, formatPrice, humanize, shortDate } from "@/lib/utils/format";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Download } from "lucide-react";
import { useState } from "react";
import { parseDecimal } from "../order-math";

/** Statuses where an order is still working (or about to be) and can be cancelled. */
export const OPEN_STATUSES = ["STOP_PENDING", "RECEIVED", "VALIDATED", "FUNDS_RESERVED", "SENT_TO_MATCHING", "OPEN", "PARTIALLY_FILLED", "CANCEL_REQUESTED"];

const TYPE_LABELS: Record<OrderType, string> = { LIMIT: "Limit", MARKET: "Market", STOP_LIMIT: "Stop-limit", POST_ONLY: "Post-only" };

function SideText({ side }: Readonly<{ side: string }>) {
  return <span className={cn("font-medium", side === "BUY" ? "text-buy" : "text-sell")}>{side === "BUY" ? "Buy" : "Sell"}</span>;
}

function FillBar({ order }: Readonly<{ order: OrderView }>) {
  const pct = order.quantity ? Math.min(100, (order.filledQuantity / order.quantity) * 100) : 0;
  return (
    <span className="inline-flex items-center gap-2">
      <span aria-hidden className="h-1 w-12 overflow-hidden rounded-full bg-white/[0.08]">
        <span className="block h-full rounded-full bg-ion" style={{ width: `${pct}%` }} />
      </span>
      <span className="num text-xs text-mist">{pct.toFixed(0)}%</span>
    </span>
  );
}

function useInvalidateTrading() {
  const queryClient = useQueryClient();
  return () => {
    for (const key of [queryKeys.openOrders, queryKeys.orderHistory, queryKeys.balances, queryKeys.dashboardPortfolio]) {
      void queryClient.invalidateQueries({ queryKey: key });
    }
  };
}

/* ---- Open orders --------------------------------------------------------- */

export function OpenOrdersTable({ market, compact = false, allowEdit = !compact }: Readonly<{ market?: string; compact?: boolean; allowEdit?: boolean }>) {
  const invalidate = useInvalidateTrading();
  const query = useQuery({ queryKey: queryKeys.openOrders, queryFn: heliumApi.openOrders });
  const [editing, setEditing] = useState<OrderView | null>(null);
  const [cancelling, setCancelling] = useState<Set<string>>(new Set());

  const cancel = useMutation({
    mutationFn: (id: string) => heliumApi.cancelOrder(id),
    onMutate: (id) => setCancelling((current) => new Set(current).add(id)),
    onSuccess: () => toast("Cancellation requested", "success"),
    onError: (error) => toast(errorMessage(error), "danger"),
    onSettled: (_data, _error, id) => {
      setCancelling((current) => {
        const next = new Set(current);
        next.delete(id);
        return next;
      });
      invalidate();
    }
  });

  const cancelAll = useMutation({
    mutationFn: async (ids: string[]) => {
      const results = await Promise.allSettled(ids.map((id) => heliumApi.cancelOrder(id)));
      return results.filter((result) => result.status === "rejected").length;
    },
    onSuccess: (failed, ids) => {
      if (failed) toast(`${ids.length - failed} of ${ids.length} cancellations requested. Try the rest again.`, "danger");
      else toast(`${ids.length === 1 ? "Cancellation" : `${ids.length} cancellations`} requested`, "success");
      invalidate();
    }
  });

  if (query.isLoading) return <LoadingState label="Loading open orders" rows={compact ? 2 : 3} />;
  if (query.isError) return <ErrorState error={query.error} onRetry={() => void query.refetch()} title="Open orders are unavailable" />;

  const orders = (query.data ?? [])
    .filter((order) => OPEN_STATUSES.includes(order.status))
    .filter((order) => !market || order.marketSymbol === market)
    .sort((left, right) => Date.parse(right.createdAt) - Date.parse(left.createdAt));

  if (!orders.length) {
    return (
      <EmptyState
        detail={market ? `Orders you place on ${pairLabel(market)} show up here until they fill or you cancel them.` : "Orders you place show up here until they fill or you cancel them."}
        framed={!compact}
        title="No open orders"
      />
    );
  }

  const cancellable = orders.filter((order) => order.status !== "CANCEL_REQUESTED").map((order) => order.id);

  return (
    <div className="space-y-3">
      {cancellable.length > 1 ? (
        <div className="flex justify-end">
          <Button disabled={cancelAll.isPending} onClick={() => cancelAll.mutate(cancellable)} size="sm" variant="ghost">
            {cancelAll.isPending ? "Cancelling…" : `Cancel all ${cancellable.length}`}
          </Button>
        </div>
      ) : null}
      <DataTable
        caption="Open orders"
        columns={[
          "Date",
          "Pair",
          "Type",
          "Side",
          { label: "Price", align: "right" },
          { label: "Amount", align: "right" },
          "Filled",
          "Status",
          { label: <span className="sr-only">Actions</span>, align: "right" }
        ]}
        dense={compact}
        framed={!compact}
        minWidth={820}
        rowKey={(index) => orders[index].id}
        rows={orders.map((order) => [
          <span className="text-mist" key="date">
            {shortDate(order.createdAt)}
          </span>,
          pairLabel(order.marketSymbol),
          <span key="type">
            {TYPE_LABELS[order.orderType] ?? humanize(order.orderType)}
            <span className="ml-1.5 text-xs text-mist">{order.timeInForce}</span>
          </span>,
          <SideText key="side" side={order.side} />,
          order.limitPrice !== null ? formatPrice(order.limitPrice) : <span className="text-mist">Market</span>,
          formatAmount(order.quantity),
          <FillBar key="fill" order={order} />,
          <Badge key="status" tone={statusTone(order.status)}>
            {order.status === "STOP_PENDING" ? "Waiting for trigger" : humanize(order.status)}
          </Badge>,
          <span className="flex justify-end gap-1.5" key="actions">
            {allowEdit && order.limitPrice !== null && order.status !== "CANCEL_REQUESTED" ? (
              <Button onClick={() => setEditing(order)} size="sm" variant="ghost">
                Edit
              </Button>
            ) : null}
            <Button
              disabled={order.status === "CANCEL_REQUESTED" || cancelling.has(order.id)}
              onClick={() => cancel.mutate(order.id)}
              size="sm"
              variant="secondary"
            >
              {order.status === "CANCEL_REQUESTED" || cancelling.has(order.id) ? "Cancelling…" : "Cancel"}
              <span className="sr-only">
                {" "}
                {order.side === "BUY" ? "buy" : "sell"} order for {formatAmount(order.quantity)} {pairLabel(order.marketSymbol)}
              </span>
            </Button>
          </span>
        ])}
      />
      <EditOrderDialog onClose={() => setEditing(null)} order={editing} />
    </div>
  );
}

/**
 * Orders can't be amended in place, so editing cancels the order and places a
 * new one with the same side and time in force. We say so before it happens.
 */
function EditOrderDialog({ order, onClose }: Readonly<{ order: OrderView | null; onClose: () => void }>) {
  const invalidate = useInvalidateTrading();
  const [price, setPrice] = useState("");
  const [quantity, setQuantity] = useState("");
  const [lastOrderId, setLastOrderId] = useState<string | null>(null);
  if (order && order.id !== lastOrderId) {
    setLastOrderId(order.id);
    setPrice(String(order.limitPrice ?? ""));
    setQuantity(String(order.remainingQuantity || order.quantity));
  }

  const replace = useMutation({
    mutationFn: async () => {
      if (!order) return;
      await heliumApi.cancelOrder(order.id);
      await heliumApi.placeOrder({
        clientOrderId: crypto.randomUUID(),
        market: order.marketSymbol,
        side: order.side,
        type: order.orderType === "POST_ONLY" ? "POST_ONLY" : "LIMIT",
        timeInForce: order.timeInForce,
        quantity: quantity.trim(),
        price: price.trim()
      });
    },
    onSuccess: () => {
      toast("Order updated", "success");
      invalidate();
      onClose();
    },
    onError: (error) => {
      invalidate();
      toast(errorMessage(error), "danger");
    }
  });

  const valid = Boolean(parseDecimal(price)) && Boolean(parseDecimal(quantity));
  return (
    <Dialog
      description={order ? `${order.side === "BUY" ? "Buy" : "Sell"} ${pairLabel(order.marketSymbol)}` : undefined}
      footer={
        <>
          <Button onClick={onClose} variant="secondary">
            Keep order
          </Button>
          <Button disabled={!valid || replace.isPending} onClick={() => replace.mutate()}>
            {replace.isPending ? "Updating…" : "Update order"}
          </Button>
        </>
      }
      onClose={onClose}
      open={Boolean(order)}
      size="sm"
      title="Edit order"
    >
      {order ? (
        <div className="space-y-4">
          <Field label="Price">
            <AmountInput onChange={(event) => setPrice(event.target.value)} unit={pairLabel(order.marketSymbol).split("/")[1]} value={price} />
          </Field>
          <Field label="Amount">
            <AmountInput onChange={(event) => setQuantity(event.target.value)} value={quantity} />
          </Field>
          <MetricRow label="Already filled" value={formatAmount(order.filledQuantity)} />
          <Notice tone="info">Updating cancels this order and places a new one, so it joins the back of the queue at its price.</Notice>
          {replace.isError ? <Notice tone="danger">{errorMessage(replace.error)} Check your open orders before trying again.</Notice> : null}
        </div>
      ) : null}
    </Dialog>
  );
}

/* ---- Order history ------------------------------------------------------- */

export function OrderHistoryTable({ market, compact = false }: Readonly<{ market?: string; compact?: boolean }>) {
  const query = useQuery({ queryKey: queryKeys.orderHistory, queryFn: heliumApi.orderHistory });
  if (query.isLoading) return <LoadingState label="Loading order history" rows={compact ? 2 : 3} />;
  if (query.isError) return <ErrorState error={query.error} onRetry={() => void query.refetch()} title="Order history is unavailable" />;
  const orders = (query.data ?? [])
    .filter((order) => !market || order.marketSymbol === market)
    .sort((left, right) => Date.parse(right.updatedAt) - Date.parse(left.updatedAt))
    .slice(0, compact ? 50 : 500);
  if (!orders.length) return <EmptyState detail="Every order you place is listed here, including cancelled ones." framed={!compact} title="No orders yet" />;
  return (
    <DataTable
      caption="Order history"
      columns={[
        "Date",
        "Pair",
        "Type",
        "Side",
        { label: "Price", align: "right" },
        { label: "Avg. fill", align: "right" },
        { label: "Amount", align: "right" },
        { label: "Filled", align: "right" },
        "Status"
      ]}
      dense={compact}
      framed={!compact}
      minWidth={860}
      rowKey={(index) => orders[index].id}
      rows={orders.map((order) => [
        <span className="text-mist" key="date">
          {shortDate(order.updatedAt)}
        </span>,
        pairLabel(order.marketSymbol),
        TYPE_LABELS[order.orderType] ?? humanize(order.orderType),
        <SideText key="side" side={order.side} />,
        order.limitPrice !== null ? formatPrice(order.limitPrice) : <span className="text-mist">Market</span>,
        formatPrice(order.averageExecutionPrice),
        formatAmount(order.quantity),
        formatAmount(order.filledQuantity),
        <Badge key="status" tone={statusTone(order.status)}>
          {humanize(order.status)}
        </Badge>
      ])}
    />
  );
}

/* ---- Trade history ------------------------------------------------------- */

export function TradeHistoryTable({ market, compact = false }: Readonly<{ market?: string; compact?: boolean }>) {
  const query = useQuery({ queryKey: queryKeys.trades, queryFn: heliumApi.tradeHistory });
  if (query.isLoading) return <LoadingState label="Loading trade history" rows={compact ? 2 : 3} />;
  if (query.isError) return <ErrorState error={query.error} onRetry={() => void query.refetch()} title="Trade history is unavailable" />;
  const trades = (query.data ?? []).filter((trade) => !market || trade.market === market).sort((left, right) => Date.parse(right.time) - Date.parse(left.time));
  if (!trades.length) return <EmptyState detail="When one of your orders fills, the fill appears here with its price and fee." framed={!compact} title="No trades yet" />;
  return (
    <div className="space-y-3">
      {!compact ? (
        <div className="flex justify-end">
          <Button onClick={() => downloadTradesCsv(trades)} size="sm" variant="secondary">
            <Download aria-hidden className="h-4 w-4" />
            Download CSV
          </Button>
        </div>
      ) : null}
      <DataTable
        caption="Trade history"
        columns={["Date", "Pair", "Side", { label: "Price", align: "right" }, { label: "Amount", align: "right" }, { label: "Value", align: "right" }, { label: "Fee", align: "right" }]}
        dense={compact}
        framed={!compact}
        minWidth={720}
        rowKey={(index) => trades[index].executionId}
        rows={(compact ? trades.slice(0, 50) : trades).map((trade) => [
          <span className="text-mist" key="date">
            {shortDate(trade.time)}
          </span>,
          pairLabel(trade.market),
          <SideText key="side" side={String(trade.side)} />,
          formatPrice(trade.price),
          formatAmount(trade.quantity),
          formatFixed(trade.price * trade.quantity, 2),
          formatAmount(trade.fee)
        ])}
      />
    </div>
  );
}

function downloadTradesCsv(trades: TradeRecord[]) {
  const header = ["time", "market", "side", "price", "quantity", "fee", "execution_id"];
  const lines = trades.map((trade) => [trade.time, trade.market, trade.side, trade.price, trade.quantity, trade.fee, trade.executionId].map((cell) => JSON.stringify(cell ?? "")).join(","));
  const url = URL.createObjectURL(new Blob([[header.join(","), ...lines].join("\n")], { type: "text/csv" }));
  const anchor = document.createElement("a");
  anchor.href = url;
  anchor.download = "helium-trades.csv";
  anchor.click();
  URL.revokeObjectURL(url);
}

/* ---- Balances ------------------------------------------------------------ */

export function BalancesTable({ compact = false }: Readonly<{ compact?: boolean }>) {
  const query = useQuery({ queryKey: queryKeys.balances, queryFn: heliumApi.balances });
  if (query.isLoading) return <LoadingState label="Loading balances" rows={2} />;
  if (query.isError) return <ErrorState error={query.error} onRetry={() => void query.refetch()} title="Balances are unavailable" />;
  const balances = (query.data ?? []).filter((balance) => balance.available > 0 || balance.locked > 0);
  if (!balances.length) return <EmptyState detail="Deposit funds to start trading." framed={!compact} title="No balances yet" />;
  return (
    <DataTable
      caption="Balances"
      columns={["Asset", { label: "Available", align: "right" }, { label: "In orders", align: "right" }, { label: "Total", align: "right" }]}
      dense={compact}
      framed={!compact}
      minWidth={480}
      rowKey={(index) => balances[index].asset}
      rows={balances.map((balance) => [
        <span className="font-medium text-pearl" key="asset">
          {balance.asset}
        </span>,
        formatAmount(balance.available),
        formatAmount(balance.locked),
        formatAmount(balance.available + balance.locked)
      ])}
    />
  );
}

/* ---- Page-level exports (Orders pages) ----------------------------------- */

export function OpenOrders() {
  return <OpenOrdersTable />;
}

export function OrderHistory() {
  return <OrderHistoryTable />;
}

export function TradeHistory() {
  return <TradeHistoryTable />;
}
