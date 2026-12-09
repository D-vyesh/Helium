"use client";

import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { AmountInput, Field } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { Select } from "@/components/ui/select";
import { EmptyState, ErrorState, LoadingState } from "@/components/ui/state";
import { Switch } from "@/components/ui/switch";
import { toast } from "@/components/ui/toast";
import { pairLabel, useMarkets } from "@/features/market-data/hooks";
import { heliumApi } from "@/lib/api/client";
import { errorMessage } from "@/lib/api/errors";
import type { PriceAlert, PriceAlertCondition } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { formatAmount, formatPrice, shortDate } from "@/lib/utils/format";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { BellRing, Trash2 } from "lucide-react";
import { useState } from "react";

const CONDITIONS: { value: PriceAlertCondition; label: string; unit: "price" | "percent" | "volume" }[] = [
  { value: "PRICE_ABOVE", label: "Price is above", unit: "price" },
  { value: "PRICE_BELOW", label: "Price is below", unit: "price" },
  { value: "CROSSES_ABOVE", label: "Price crosses above", unit: "price" },
  { value: "CROSSES_BELOW", label: "Price crosses below", unit: "price" },
  { value: "CHANGE_PERCENT_ABOVE", label: "24h change is more than", unit: "percent" },
  { value: "VOLUME_ABOVE", label: "24h volume is more than", unit: "volume" }
];

function describe(alert: PriceAlert) {
  const condition = CONDITIONS.find((item) => item.value === alert.conditionType);
  if (!condition) return `${alert.conditionType} ${formatAmount(alert.threshold)}`;
  const value = condition.unit === "percent" ? `${formatAmount(alert.threshold, 2)}%` : condition.unit === "price" ? formatPrice(alert.threshold) : formatAmount(alert.threshold);
  return `${condition.label} ${value}`;
}

export function PriceAlertsSection() {
  const queryClient = useQueryClient();
  const markets = useMarkets();
  const alerts = useQuery({ queryKey: queryKeys.priceAlerts, queryFn: heliumApi.priceAlerts });
  const [marketSymbol, setMarketSymbol] = useState("BTCUSDT");
  const [conditionType, setConditionType] = useState<PriceAlertCondition>("PRICE_ABOVE");
  const [threshold, setThreshold] = useState("");
  const [repeating, setRepeating] = useState(false);
  const [email, setEmail] = useState(false);
  const [touched, setTouched] = useState(false);
  const refresh = () => void queryClient.invalidateQueries({ queryKey: queryKeys.priceAlerts });

  const condition = CONDITIONS.find((item) => item.value === conditionType) ?? CONDITIONS[0];
  const market = markets.data?.find((item) => item.symbol === marketSymbol);
  const thresholdError = !threshold.trim() ? "Enter a value." : !/^\d+(\.\d+)?$/.test(threshold.trim()) || Number(threshold) <= 0 ? "Enter a positive number." : undefined;

  const create = useMutation({
    mutationFn: () =>
      heliumApi.createPriceAlert({
        marketSymbol,
        conditionType,
        threshold: threshold.trim(),
        repeating,
        enabled: true,
        deliveryInApp: true,
        deliveryEmail: email,
        deliveryPush: false
      }),
    onSuccess: () => {
      toast("Alert created", "success");
      setThreshold("");
      setTouched(false);
      refresh();
    }
  });
  const toggle = useMutation({
    mutationFn: (alert: PriceAlert) => (alert.enabled ? heliumApi.disablePriceAlert(alert.id) : heliumApi.enablePriceAlert(alert.id)),
    onSuccess: refresh,
    onError: (error) => toast(errorMessage(error), "danger")
  });
  const remove = useMutation({
    mutationFn: (alertId: string) => heliumApi.deletePriceAlert(alertId),
    onSuccess: () => {
      toast("Alert deleted", "info");
      refresh();
    },
    onError: (error) => toast(errorMessage(error), "danger")
  });

  const unit = condition.unit === "percent" ? "%" : condition.unit === "price" ? (market?.quoteAsset ?? "USDT") : (market?.baseAsset ?? "");

  return (
    <div className="grid gap-5 xl:grid-cols-[400px_minmax(0,1fr)]">
      <Card className="h-fit">
        <CardHeader>
          <CardTitle>New alert</CardTitle>
          <CardDescription>We check live prices and notify you when the condition is met.</CardDescription>
        </CardHeader>
        <form
          className="space-y-4 p-4"
          noValidate
          onSubmit={(event) => {
            event.preventDefault();
            setTouched(true);
            if (!thresholdError) create.mutate();
          }}
        >
          <Field htmlFor="alert-market" label="Market">
            <Select
              id="alert-market"
              label="Market"
              onValueChange={setMarketSymbol}
              options={(markets.data ?? [{ symbol: marketSymbol, baseAsset: "", quoteAsset: "" }]).map((item) => ({ value: item.symbol, label: pairLabel(item.symbol, item.baseAsset ? item : null) }))}
              value={marketSymbol}
            />
          </Field>
          <Field htmlFor="alert-condition" label="When">
            <Select
              id="alert-condition"
              label="Condition"
              onValueChange={(value) => setConditionType(value as PriceAlertCondition)}
              options={CONDITIONS.map((item) => ({ value: item.value, label: item.label }))}
              value={conditionType}
            />
          </Field>
          <Field error={touched ? thresholdError : undefined} htmlFor="alert-threshold" label="Value">
            <AmountInput id="alert-threshold" invalid={touched && Boolean(thresholdError)} onChange={(event) => setThreshold(event.target.value)} placeholder="0.00" unit={unit} value={threshold} />
          </Field>
          <div className="space-y-3 border-t border-border/60 pt-4">
            <Switch checked={repeating} description="Off: the alert switches itself off after it fires once." label="Keep alerting" onCheckedChange={setRepeating} />
            <Switch checked={email} description="Alerts always appear in your notifications." label="Also email me" onCheckedChange={setEmail} />
          </div>
          {create.isError ? <Notice tone="danger">{errorMessage(create.error)}</Notice> : null}
          <Button className="w-full" disabled={create.isPending} type="submit">
            {create.isPending ? "Creating…" : "Create alert"}
          </Button>
        </form>
      </Card>

      <Card className="h-fit">
        <CardHeader>
          <CardTitle>Your alerts</CardTitle>
        </CardHeader>
        {alerts.isLoading ? (
          <LoadingState className="border-0 bg-transparent shadow-none" label="Loading alerts" rows={2} />
        ) : alerts.isError ? (
          <div className="p-4">
            <ErrorState error={alerts.error} onRetry={() => void alerts.refetch()} title="Your alerts didn't load" />
          </div>
        ) : !alerts.data?.length ? (
          <EmptyState detail="Create an alert to hear about a price move without watching the chart." framed={false} icon={<BellRing aria-hidden className="h-4 w-4" />} title="No alerts yet" />
        ) : (
          <ul className="divide-y divide-border/50">
            {alerts.data.map((alert) => (
              <li className="flex flex-col gap-3 px-4 py-3.5 sm:flex-row sm:items-center" key={alert.id}>
                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="text-sm font-medium text-pearl">{pairLabel(alert.marketSymbol)}</span>
                    {alert.repeating ? <Badge>Repeats</Badge> : null}
                    {alert.deliveryEmail ? <Badge>Email</Badge> : null}
                  </div>
                  <p className="num mt-0.5 text-sm text-pearl/90">{describe(alert)}</p>
                  <p className="mt-0.5 text-xs text-mist">
                    {alert.triggeredAt ? `Last fired ${shortDate(alert.triggeredAt)}` : "Hasn't fired yet"}
                    {alert.lastEvaluatedPrice !== null ? ` · Last price ${formatPrice(alert.lastEvaluatedPrice)}` : ""}
                  </p>
                </div>
                <div className="flex items-center gap-3">
                  <Switch
                    checked={alert.enabled}
                    className="items-center"
                    disabled={toggle.isPending}
                    label={<span className="text-xs text-mist">{alert.enabled ? "On" : "Off"}</span>}
                    onCheckedChange={() => toggle.mutate(alert)}
                  />
                  <Button aria-label={`Delete alert for ${pairLabel(alert.marketSymbol)}`} disabled={remove.isPending} onClick={() => remove.mutate(alert.id)} size="icon" variant="ghost">
                    <Trash2 aria-hidden />
                  </Button>
                </div>
              </li>
            ))}
          </ul>
        )}
      </Card>
    </div>
  );
}
