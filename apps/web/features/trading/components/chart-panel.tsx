"use client";

import { ChartCredit } from "@/components/charts/chart-credit";
import { INDICATORS, PriceChart, type ChartStyle, type CrosshairKind, type IndicatorKey } from "@/components/charts/price-chart";
import { Button } from "@/components/ui/button";
import { Dropdown, DropdownCheckboxItem, DropdownItem, DropdownLabel, DropdownSeparator } from "@/components/ui/dropdown";
import { ErrorState } from "@/components/ui/state";
import { Tooltip } from "@/components/ui/tooltip";
import { TIMEFRAMES, timeframe, type Timeframe } from "@/lib/market/candles";
import { cn } from "@/lib/utils/cn";
import { formatPrice } from "@/lib/utils/format";
import { Activity, AreaChart, BarChart3, CandlestickChart, Check, Crosshair, LineChart, Magnet, Maximize2, Minimize2, Minus, Trash2, X } from "lucide-react";
import { useEffect, useState } from "react";
import { useChartBars, useLocalState, usePreferences } from "../hooks";

const STYLES: { value: ChartStyle; label: string; icon: typeof CandlestickChart }[] = [
  { value: "candles", label: "Candles", icon: CandlestickChart },
  { value: "bars", label: "Bars", icon: BarChart3 },
  { value: "line", label: "Line", icon: LineChart },
  { value: "area", label: "Area", icon: AreaChart }
];

function styleFromPreference(value: string | undefined): ChartStyle | null {
  if (value === "BARS") return "bars";
  if (value === "LINE") return "line";
  if (value === "CANDLES") return "candles";
  return null;
}

export function ChartPanel({ symbol, className }: Readonly<{ symbol: string; className?: string }>) {
  const preferences = usePreferences();
  const [interval, setChartInterval] = useLocalState<Timeframe | null>("helium.chart.interval", null);
  const [style, setStyle] = useLocalState<ChartStyle | null>("helium.chart.style", null);
  const [indicators, setIndicators] = useLocalState<IndicatorKey[]>("helium.chart.indicators", []);
  const [crosshair, setCrosshair] = useLocalState<CrosshairKind>("helium.chart.crosshair", "magnet");
  const [lines, setLines] = useLocalState<number[]>(`helium.chart.lines.${symbol}`, []);
  const [placing, setPlacing] = useState(false);
  const [fullscreen, setFullscreen] = useState(false);

  // Fall back to the saved account preferences until the user picks something on this device.
  const activeInterval = interval ?? timeframe(preferences.data?.chartInterval).label;
  const activeStyle = style ?? styleFromPreference(preferences.data?.chartStyle) ?? "candles";
  const data = useChartBars(symbol, activeInterval);

  useEffect(() => {
    if (!fullscreen) return;
    const onKey = (event: KeyboardEvent) => event.key === "Escape" && setFullscreen(false);
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [fullscreen]);

  useEffect(() => {
    if (!placing) return;
    const onKey = (event: KeyboardEvent) => event.key === "Escape" && setPlacing(false);
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [placing]);

  const StyleIcon = STYLES.find((item) => item.value === activeStyle)?.icon ?? CandlestickChart;
  const toggleIndicator = (key: IndicatorKey, on: boolean) =>
    setIndicators((current) => (on ? [...new Set([...current, key])] : current.filter((item) => item !== key)));

  return (
    <section
      aria-label="Price chart"
      className={cn("panel flex min-h-0 flex-col overflow-hidden rounded-lg", fullscreen && "fixed inset-2 z-[60] rounded-xl shadow-lift sm:inset-4", className)}
    >
      <div className="flex flex-wrap items-center gap-1 border-b border-border/70 px-2 py-1.5">
        <div aria-label="Timeframe" className="flex items-center gap-0.5 overflow-x-auto" role="radiogroup">
          {TIMEFRAMES.map((item) => (
            <button
              aria-checked={activeInterval === item.label}
              className={cn(
                "h-7 shrink-0 rounded-sm px-2 text-xs font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                activeInterval === item.label ? "bg-white/[0.08] text-pearl" : "text-mist hover:text-pearl"
              )}
              key={item.label}
              onClick={() => setChartInterval(item.label)}
              role="radio"
              type="button"
            >
              {item.label}
            </button>
          ))}
        </div>
        <span aria-hidden className="mx-1 h-5 w-px bg-border/80" />
        <Dropdown ariaLabel="Chart style" align="start" label={<StyleIcon aria-hidden className="h-4 w-4" />} triggerClassName="h-7 border-0 bg-transparent px-2 text-mist hover:text-pearl">
          <DropdownLabel>Chart style</DropdownLabel>
          {STYLES.map((item) => (
            <DropdownItem key={item.value} onClick={() => setStyle(item.value)}>
              <item.icon aria-hidden />
              <span className="flex-1">{item.label}</span>
              {activeStyle === item.value ? <Check aria-hidden className="text-ion" /> : null}
            </DropdownItem>
          ))}
        </Dropdown>
        <Dropdown
          align="start"
          label={
            <>
              <Activity aria-hidden className="h-4 w-4" />
              <span className="sr-only sm:not-sr-only">Indicators</span>
              {indicators.length ? <span className="num rounded-full bg-ion/20 px-1.5 text-[0.6875rem] text-ion">{indicators.length}</span> : null}
            </>
          }
          triggerClassName="h-7 border-0 bg-transparent px-2 text-xs text-mist hover:text-pearl"
        >
          <DropdownLabel>On the price chart</DropdownLabel>
          {INDICATORS.filter((item) => !item.pane).map((item) => (
            <DropdownCheckboxItem checked={indicators.includes(item.key)} detail={item.detail} key={item.key} onCheckedChange={(on) => toggleIndicator(item.key, on)}>
              {item.label}
            </DropdownCheckboxItem>
          ))}
          <DropdownSeparator />
          <DropdownLabel>Below the chart</DropdownLabel>
          {INDICATORS.filter((item) => item.pane).map((item) => (
            <DropdownCheckboxItem checked={indicators.includes(item.key)} detail={item.detail} key={item.key} onCheckedChange={(on) => toggleIndicator(item.key, on)}>
              {item.label}
            </DropdownCheckboxItem>
          ))}
        </Dropdown>
        <span aria-hidden className="mx-1 h-5 w-px bg-border/80" />
        <Tooltip label={crosshair === "magnet" ? "Crosshair snaps to prices" : "Crosshair moves freely"}>
          <button
            aria-label={crosshair === "magnet" ? "Crosshair snaps to prices. Switch to free movement" : "Crosshair moves freely. Switch to snapping"}
            className="grid h-7 w-7 place-items-center rounded-sm text-mist transition-colors hover:text-pearl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
            onClick={() => setCrosshair(crosshair === "magnet" ? "free" : "magnet")}
            type="button"
          >
            {crosshair === "magnet" ? <Magnet aria-hidden className="h-4 w-4" /> : <Crosshair aria-hidden className="h-4 w-4" />}
          </button>
        </Tooltip>
        <Tooltip label={placing ? "Click the chart to place a line (Esc to stop)" : "Draw a horizontal price line"}>
          <button
            aria-label="Draw a horizontal price line"
            aria-pressed={placing}
            className={cn(
              "grid h-7 w-7 place-items-center rounded-sm transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
              placing ? "bg-warning/15 text-warning" : "text-mist hover:text-pearl"
            )}
            onClick={() => setPlacing((value) => !value)}
            type="button"
          >
            <Minus aria-hidden className="h-4 w-4" />
          </button>
        </Tooltip>
        {lines.length ? (
          <Tooltip label={`Remove ${lines.length === 1 ? "the price line" : `all ${lines.length} price lines`}`}>
            <button
              aria-label="Remove price lines"
              className="grid h-7 w-7 place-items-center rounded-sm text-mist transition-colors hover:text-sell focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              onClick={() => setLines([])}
              type="button"
            >
              <Trash2 aria-hidden className="h-4 w-4" />
            </button>
          </Tooltip>
        ) : null}
        <div className="ml-auto flex items-center gap-2">
          <Tooltip label={fullscreen ? "Exit full screen (Esc)" : "Full screen"}>
            <button
              aria-label={fullscreen ? "Exit full screen" : "Full screen chart"}
              className="grid h-7 w-7 place-items-center rounded-sm text-mist transition-colors hover:text-pearl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              onClick={() => setFullscreen((value) => !value)}
              type="button"
            >
              {fullscreen ? <Minimize2 aria-hidden className="h-4 w-4" /> : <Maximize2 aria-hidden className="h-4 w-4" />}
            </button>
          </Tooltip>
        </div>
      </div>

      <div className="relative min-h-0 flex-1">
        {data.error && !data.bars.length ? (
          <ErrorState className="m-4" error={data.error} onRetry={data.refetch} title="Chart data is unavailable" />
        ) : data.isLoading && !data.bars.length ? (
          <div aria-busy="true" className="absolute inset-0 grid place-items-center text-sm text-mist" role="status">
            Loading chart…
          </div>
        ) : !data.bars.length ? (
          <div className="absolute inset-0 grid place-items-center px-6 text-center text-sm text-mist">
            Not enough history for the {activeInterval} timeframe yet. Try a shorter one.
          </div>
        ) : (
          <PriceChart
            bars={data.bars}
            className="absolute inset-0"
            crosshair={crosshair}
            indicators={indicators}
            onPlaceLine={(price) => {
              setLines((current) => [...current, price].slice(-8));
              setPlacing(false);
            }}
            placingLine={placing}
            priceLines={lines}
            resetKey={`${symbol}:${activeInterval}`}
            style={activeStyle}
          />
        )}
        {placing ? (
          <div className="pointer-events-none absolute left-1/2 top-3 z-10 -translate-x-1/2 rounded-full border border-warning/30 bg-canvas/90 px-3 py-1 text-xs text-warning">
            Click the chart to place a price line
          </div>
        ) : null}
      </div>
      {lines.length ? (
        <div className="flex flex-wrap items-center gap-1.5 border-t border-border/60 px-3 py-1.5 text-[0.6875rem] text-mist">
          <span>Lines</span>
          {lines.map((line, index) => (
            <button
              className="num inline-flex items-center gap-1 rounded-full border border-warning/25 px-2 py-0.5 text-warning/90 transition-colors hover:border-sell/40 hover:text-sell"
              key={`${line}-${index}`}
              onClick={() => setLines((current) => current.filter((_, position) => position !== index))}
              type="button"
            >
              <span className="sr-only">Remove line at </span>
              {formatPrice(line)}
              <X aria-hidden className="h-3 w-3" />
            </button>
          ))}
        </div>
      ) : null}
      <div className="flex min-h-7 items-center justify-between gap-3 border-t border-border/60 px-3 py-1 text-[0.6875rem] text-mist">
        <span className="truncate">{data.source === "derived" ? "Built from 1-minute candles" : null}</span>
        <ChartCredit />
      </div>
      {fullscreen ? (
        <Button className="sr-only focus:not-sr-only" onClick={() => setFullscreen(false)} size="sm" variant="secondary">
          Exit full screen
        </Button>
      ) : null}
    </section>
  );
}
