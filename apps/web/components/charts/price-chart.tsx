"use client";

import { chartUpdateKind, type Bar } from "@/lib/market/candles";
import { bollinger, ema, macd, rsi, sma, type Series } from "@/lib/market/indicators";
import { chartColors } from "@/lib/theme/chart-colors";
import { cn } from "@/lib/utils/cn";
import { formatCompact, formatPrice } from "@/lib/utils/format";
import {
  AreaSeries,
  BarSeries,
  CandlestickSeries,
  ColorType,
  CrosshairMode,
  HistogramSeries,
  LineSeries,
  LineStyle,
  TickMarkType,
  createChart,
  type IChartApi,
  type IPriceLine,
  type ISeriesApi,
  type LogicalRange,
  type MouseEventParams,
  type SeriesType,
  type Time,
  type UTCTimestamp
} from "lightweight-charts";
import { useEffect, useMemo, useRef, useState } from "react";

export type ChartStyle = "candles" | "bars" | "line" | "area";
export type IndicatorKey = "sma" | "ema" | "bollinger" | "rsi" | "macd";
export type CrosshairKind = "magnet" | "free";

export const INDICATORS: readonly { key: IndicatorKey; label: string; detail: string; pane: boolean }[] = [
  { key: "sma", label: "SMA 20", detail: "Simple moving average of the last 20 closes", pane: false },
  { key: "ema", label: "EMA 50", detail: "Exponential moving average of the last 50 closes", pane: false },
  { key: "bollinger", label: "Bollinger Bands", detail: "20-period average ± 2 standard deviations", pane: false },
  { key: "rsi", label: "RSI 14", detail: "Relative Strength Index in its own pane", pane: true },
  { key: "macd", label: "MACD 12 26 9", detail: "Trend momentum in its own pane", pane: true }
];

type Legend = { open: number; high: number; low: number; close: number; volume: number } | null;

type Handles = {
  chart: IChartApi;
  main: ISeriesApi<SeriesType>;
  volume: ISeriesApi<"Histogram">;
  overlays: Partial<Record<"sma" | "ema" | "bbUpper" | "bbMiddle" | "bbLower" | "rsi" | "macd" | "signal", ISeriesApi<"Line">>>;
  macdHistogram?: ISeriesApi<"Histogram">;
  priceLines: IPriceLine[];
};

const time = (seconds: number) => seconds as UTCTimestamp;

function lineData(bars: readonly Bar[], values: Series) {
  const out: { time: UTCTimestamp; value: number }[] = [];
  values.forEach((value, index) => {
    if (value !== null && Number.isFinite(value)) out.push({ time: time(bars[index].time), value });
  });
  return out;
}

/**
 * Price chart on lightweight-charts. The chart is rebuilt when its structure
 * changes (style, indicators, crosshair). Live data patches only the newest
 * bars, and the view is re-fitted only when `resetKey` changes, so the user's
 * zoom and scroll position survive every update.
 */
export function PriceChart({
  bars,
  style = "candles",
  indicators = [],
  crosshair = "magnet",
  priceLines = [],
  placingLine = false,
  onPlaceLine,
  resetKey,
  className
}: Readonly<{
  bars: readonly Bar[];
  style?: ChartStyle;
  indicators?: readonly IndicatorKey[];
  crosshair?: CrosshairKind;
  priceLines?: readonly number[];
  placingLine?: boolean;
  onPlaceLine?: (price: number) => void;
  /** Changing this (symbol + timeframe) re-fits the view to the data. */
  resetKey?: string;
  className?: string;
}>) {
  const containerRef = useRef<HTMLDivElement>(null);
  const handlesRef = useRef<Handles | null>(null);
  const barsRef = useRef(bars);
  barsRef.current = bars;
  const placeRef = useRef({ placingLine, onPlaceLine });
  placeRef.current = { placingLine, onPlaceLine };
  const fittedKeyRef = useRef<string | undefined>(undefined);
  /** The bars last drawn, and on which chart instance. */
  const fedRef = useRef<{ handles: Handles; bars: readonly Bar[] } | null>(null);
  /** The view of a chart that was rebuilt (new style or indicators), to restore on the new one. */
  const keptRangeRef = useRef<LogicalRange | null>(null);
  const [legend, setLegend] = useState<Legend>(null);

  const indicatorKey = [...indicators].sort().join(",");

  // Build the chart and its series.
  useEffect(() => {
    const container = containerRef.current;
    if (!container) return;
    const active = new Set(indicatorKey ? (indicatorKey.split(",") as IndicatorKey[]) : []);
    const chart = createChart(container, {
      autoSize: true,
      layout: {
        background: { type: ColorType.Solid, color: "transparent" },
        textColor: chartColors.text,
        // Canvas can't read CSS variables; use the resolved IBM Plex family.
        fontFamily: getComputedStyle(container).fontFamily,
        fontSize: 11,
        // The TradingView credit the licence asks for is a link beside the chart (ChartCredit), not on the plot.
        attributionLogo: false,
        panes: { separatorColor: chartColors.border, separatorHoverColor: "rgba(124, 196, 255, 0.25)" }
      },
      grid: { vertLines: { color: chartColors.grid }, horzLines: { color: chartColors.grid } },
      crosshair: {
        mode: crosshair === "magnet" ? CrosshairMode.Magnet : CrosshairMode.Normal,
        vertLine: { color: chartColors.crosshair, labelBackgroundColor: "#1A2336" },
        horzLine: { color: chartColors.crosshair, labelBackgroundColor: "#1A2336" }
      },
      rightPriceScale: { borderColor: chartColors.border, scaleMargins: { top: 0.08, bottom: 0.22 } },
      timeScale: {
        borderColor: chartColors.border,
        timeVisible: true,
        secondsVisible: false,
        rightOffset: 6,
        tickMarkFormatter: (value: Time, type: TickMarkType) => {
          const date = new Date((value as number) * 1000);
          if (type === TickMarkType.Year) return String(date.getFullYear());
          if (type === TickMarkType.Month) return date.toLocaleDateString(undefined, { month: "short" });
          if (type === TickMarkType.DayOfMonth) return date.toLocaleDateString(undefined, { day: "numeric", month: "short" });
          return date.toLocaleTimeString(undefined, { hour: "2-digit", minute: "2-digit", hour12: false });
        }
      },
      localization: {
        timeFormatter: (value: Time) =>
          new Date((value as number) * 1000).toLocaleString(undefined, { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit", hour12: false }),
        priceFormatter: (price: number) => formatPrice(price)
      }
    });

    let main: ISeriesApi<SeriesType>;
    if (style === "bars") {
      main = chart.addSeries(BarSeries, { upColor: chartColors.up, downColor: chartColors.down, thinBars: false });
    } else if (style === "line") {
      main = chart.addSeries(LineSeries, { color: chartColors.ion, lineWidth: 2, priceLineColor: chartColors.ion });
    } else if (style === "area") {
      main = chart.addSeries(AreaSeries, {
        lineColor: chartColors.ion,
        topColor: "rgba(124, 196, 255, 0.22)",
        bottomColor: "rgba(124, 196, 255, 0)",
        lineWidth: 2
      });
    } else {
      main = chart.addSeries(CandlestickSeries, {
        upColor: chartColors.up,
        downColor: chartColors.down,
        wickUpColor: chartColors.up,
        wickDownColor: chartColors.down,
        borderVisible: false
      });
    }

    const volume = chart.addSeries(HistogramSeries, { priceFormat: { type: "volume" }, priceScaleId: "volume", lastValueVisible: false, priceLineVisible: false });
    volume.priceScale().applyOptions({ scaleMargins: { top: 0.82, bottom: 0 } });

    const overlays: Handles["overlays"] = {};
    const lineOptions = { lineWidth: 1 as const, lastValueVisible: false, priceLineVisible: false, crosshairMarkerVisible: false };
    if (active.has("sma")) overlays.sma = chart.addSeries(LineSeries, { ...lineOptions, color: chartColors.indicators.sma });
    if (active.has("ema")) overlays.ema = chart.addSeries(LineSeries, { ...lineOptions, color: chartColors.indicators.ema });
    if (active.has("bollinger")) {
      overlays.bbUpper = chart.addSeries(LineSeries, { ...lineOptions, color: chartColors.indicators.bollinger });
      overlays.bbMiddle = chart.addSeries(LineSeries, { ...lineOptions, color: chartColors.indicators.bollinger, lineStyle: LineStyle.Dashed });
      overlays.bbLower = chart.addSeries(LineSeries, { ...lineOptions, color: chartColors.indicators.bollinger });
    }

    let paneIndex = 0;
    let macdHistogram: ISeriesApi<"Histogram"> | undefined;
    if (active.has("rsi")) {
      paneIndex += 1;
      overlays.rsi = chart.addSeries(LineSeries, { ...lineOptions, lastValueVisible: true, color: chartColors.indicators.rsi, priceFormat: { type: "price", precision: 1, minMove: 0.1 } }, paneIndex);
      overlays.rsi.createPriceLine({ price: 70, color: "rgba(255, 92, 108, 0.45)", lineStyle: LineStyle.Dotted, lineWidth: 1, axisLabelVisible: false, title: "" });
      overlays.rsi.createPriceLine({ price: 30, color: "rgba(43, 212, 154, 0.45)", lineStyle: LineStyle.Dotted, lineWidth: 1, axisLabelVisible: false, title: "" });
    }
    if (active.has("macd")) {
      paneIndex += 1;
      macdHistogram = chart.addSeries(HistogramSeries, { lastValueVisible: false, priceLineVisible: false }, paneIndex);
      overlays.macd = chart.addSeries(LineSeries, { ...lineOptions, color: chartColors.indicators.macd }, paneIndex);
      overlays.signal = chart.addSeries(LineSeries, { ...lineOptions, color: chartColors.indicators.signal }, paneIndex);
    }
    const panes = chart.panes();
    if (panes.length > 1) {
      panes[0].setStretchFactor(3);
      for (let index = 1; index < panes.length; index += 1) panes[index].setStretchFactor(1);
    }

    const handles: Handles = { chart, main, volume, overlays, macdHistogram, priceLines: [] };
    handlesRef.current = handles;

    const onMove = (param: MouseEventParams<Time>) => {
      const data = param.seriesData.get(main) as { open?: number; high?: number; low?: number; close?: number; value?: number } | undefined;
      if (!data || param.time === undefined) {
        setLegend(null);
        return;
      }
      const bar = barsRef.current.find((item) => item.time === (param.time as number));
      setLegend(bar ? { open: bar.open, high: bar.high, low: bar.low, close: bar.close, volume: bar.volume } : null);
    };
    const onClick = (param: MouseEventParams<Time>) => {
      const { placingLine: placing, onPlaceLine: place } = placeRef.current;
      if (!placing || !place || !param.point) return;
      const price = main.coordinateToPrice(param.point.y);
      if (price !== null && Number.isFinite(price)) place(price);
    };
    // Exposes the visible bar range, so the browser tests can check that live updates keep the user's zoom.
    const onRange = (range: LogicalRange | null) => {
      if (range) container.dataset.visibleRange = `${range.from.toFixed(2)},${range.to.toFixed(2)}`;
    };
    chart.subscribeCrosshairMove(onMove);
    chart.subscribeClick(onClick);
    chart.timeScale().subscribeVisibleLogicalRangeChange(onRange);

    return () => {
      chart.unsubscribeCrosshairMove(onMove);
      chart.unsubscribeClick(onClick);
      chart.timeScale().unsubscribeVisibleLogicalRangeChange(onRange);
      keptRangeRef.current = chart.timeScale().getVisibleLogicalRange();
      chart.remove();
      handlesRef.current = null;
    };
  }, [style, indicatorKey, crosshair]);

  // Only compute indicators that are actually enabled, avoiding 5 full-series scans per tick.
  const computed = useMemo(() => {
    if (!indicatorKey) {
      return {
        sma: [] as Series,
        ema: [] as Series,
        bollinger: { upper: [] as Series, middle: [] as Series, lower: [] as Series },
        rsi: [] as Series,
        macd: { line: [] as Series, signal: [] as Series, histogram: [] as Series }
      };
    }
    const active = new Set(indicatorKey.split(",") as IndicatorKey[]);
    const closes = bars.map((bar) => bar.close);
    return {
      sma: active.has("sma") ? sma(closes, 20) : ([] as Series),
      ema: active.has("ema") ? ema(closes, 50) : ([] as Series),
      bollinger: active.has("bollinger")
        ? bollinger(closes, 20, 2)
        : { upper: [] as Series, middle: [] as Series, lower: [] as Series },
      rsi: active.has("rsi") ? rsi(closes, 14) : ([] as Series),
      macd: active.has("macd")
        ? macd(closes, 12, 26, 9)
        : { line: [] as Series, signal: [] as Series, histogram: [] as Series }
    };
  }, [bars, indicatorKey]);

  // Feed data. Runs after a rebuild too, because `handles` is read fresh.
  useEffect(() => {
    const handles = handlesRef.current;
    if (!handles) return;
    const { main, volume, overlays, macdHistogram, chart } = handles;
    const priceOnly = style === "line" || style === "area";
    const fed = fedRef.current;
    const rebuilt = !fed || fed.handles !== handles;
    const kind = rebuilt ? "replace" : chartUpdateKind(fed.bars, bars);
    fedRef.current = { handles, bars };

    const replaceAll = () => {
      main.setData(
        bars.map((bar) =>
          priceOnly ? { time: time(bar.time), value: bar.close } : { time: time(bar.time), open: bar.open, high: bar.high, low: bar.low, close: bar.close }
        )
      );
      volume.setData(bars.map((bar) => ({ time: time(bar.time), value: bar.volume, color: bar.close >= bar.open ? chartColors.upFaded : chartColors.downFaded })));
      overlays.sma?.setData(lineData(bars, computed.sma));
      overlays.ema?.setData(lineData(bars, computed.ema));
      overlays.bbUpper?.setData(lineData(bars, computed.bollinger.upper));
      overlays.bbMiddle?.setData(lineData(bars, computed.bollinger.middle));
      overlays.bbLower?.setData(lineData(bars, computed.bollinger.lower));
      overlays.rsi?.setData(lineData(bars, computed.rsi));
      overlays.macd?.setData(lineData(bars, computed.macd.line));
      overlays.signal?.setData(lineData(bars, computed.macd.signal));
      macdHistogram?.setData(
        computed.macd.histogram.flatMap((value, index) =>
          value === null ? [] : [{ time: time(bars[index].time), value, color: value >= 0 ? chartColors.indicators.histogramUp : chartColors.indicators.histogramDown }]
        )
      );
    };

    // Indicators only look back, so a new or changed last bar changes only their last values.
    const patchBar = (index: number) => {
      const bar = bars[index];
      const at = time(bar.time);
      main.update(priceOnly ? { time: at, value: bar.close } : { time: at, open: bar.open, high: bar.high, low: bar.low, close: bar.close });
      volume.update({ time: at, value: bar.volume, color: bar.close >= bar.open ? chartColors.upFaded : chartColors.downFaded });
      const patchLine = (series: ISeriesApi<"Line"> | undefined, values: Series) => {
        const value = values[index];
        if (series && value !== null && Number.isFinite(value)) series.update({ time: at, value });
      };
      patchLine(overlays.sma, computed.sma);
      patchLine(overlays.ema, computed.ema);
      patchLine(overlays.bbUpper, computed.bollinger.upper);
      patchLine(overlays.bbMiddle, computed.bollinger.middle);
      patchLine(overlays.bbLower, computed.bollinger.lower);
      patchLine(overlays.rsi, computed.rsi);
      patchLine(overlays.macd, computed.macd.line);
      patchLine(overlays.signal, computed.macd.signal);
      const histogram = computed.macd.histogram[index];
      if (macdHistogram && histogram !== null && Number.isFinite(histogram)) {
        macdHistogram.update({ time: at, value: histogram, color: histogram >= 0 ? chartColors.indicators.histogramUp : chartColors.indicators.histogramDown });
      }
    };

    if (kind === "replace") {
      replaceAll();
    } else if (kind !== "same") {
      try {
        if (kind === "append") patchBar(bars.length - 2);
        patchBar(bars.length - 1);
      } catch {
        // The library refuses out-of-order updates; reload the data instead.
        replaceAll();
      }
    }

    if (bars.length && fittedKeyRef.current !== (resetKey ?? "")) {
      // New symbol or timeframe: show the latest bars.
      fittedKeyRef.current = resetKey ?? "";
      const visible = Math.min(bars.length, 140);
      chart.timeScale().setVisibleLogicalRange({ from: bars.length - visible, to: bars.length + 4 });
    } else if (rebuilt && keptRangeRef.current) {
      // Same data on a rebuilt chart: keep the view the user had.
      chart.timeScale().setVisibleLogicalRange(keptRangeRef.current);
    }
    if (rebuilt) keptRangeRef.current = null;
  }, [bars, computed, style, indicatorKey, crosshair, resetKey]);

  // Horizontal price lines drawn by the user.
  useEffect(() => {
    const handles = handlesRef.current;
    if (!handles) return;
    handles.priceLines.forEach((line) => handles.main.removePriceLine(line));
    handles.priceLines = priceLines.map((price) =>
      handles.main.createPriceLine({ price, color: chartColors.warn, lineStyle: LineStyle.Dashed, lineWidth: 1, axisLabelVisible: true, title: "" })
    );
  }, [priceLines, style, indicatorKey, crosshair]);

  const last = bars.at(-1);
  const shown = legend ?? (last ? { open: last.open, high: last.high, low: last.low, close: last.close, volume: last.volume } : null);
  const up = shown ? shown.close >= shown.open : true;

  return (
    <div className={cn("relative h-full min-h-[200px] w-full", placingLine && "cursor-crosshair", className)} data-last-close={last?.close}>
      {shown ? (
        <div aria-hidden className="pointer-events-none absolute left-3 right-24 top-2 z-10 flex flex-wrap gap-x-3 text-[0.6875rem] text-mist">
          {(["open", "high", "low", "close"] as const).map((key) => (
            <span key={key}>
              {key.charAt(0).toUpperCase()} <span className={cn("num", up ? "text-buy" : "text-sell")}>{formatPrice(shown[key])}</span>
            </span>
          ))}
          <span>
            Vol <span className="num text-pearl/80">{formatCompact(shown.volume)}</span>
          </span>
        </div>
      ) : null}
      <div className="h-full w-full" ref={containerRef} />
    </div>
  );
}
