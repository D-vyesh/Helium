"use client";

import {
  CandlestickSeries,
  ColorType,
  HistogramSeries,
  createChart,
  type IChartApi,
  type ISeriesApi,
  type UTCTimestamp
} from "lightweight-charts";
import { useEffect, useRef } from "react";
import type { CandleResponse } from "@/lib/api/types";
import { chartColors } from "@/lib/theme/chart-colors";
import { cn } from "@/lib/utils/cn";
import { formatPrice } from "@/lib/utils/format";

const { up: UP, down: DOWN, upFaded: UP_FADED, downFaded: DOWN_FADED, grid: GRID, border: BORDER, text: TEXT } = chartColors;

export function CandlestickChart({ candles, className }: Readonly<{ candles: CandleResponse[]; className?: string }>) {
  const containerRef = useRef<HTMLDivElement>(null);
  const chartRef = useRef<IChartApi | null>(null);
  const priceSeriesRef = useRef<ISeriesApi<"Candlestick"> | null>(null);
  const volumeSeriesRef = useRef<ISeriesApi<"Histogram"> | null>(null);

  useEffect(() => {
    if (!containerRef.current) {
      return;
    }
    const chart = createChart(containerRef.current, {
      autoSize: true,
      layout: {
        background: { type: ColorType.Solid, color: "transparent" },
        textColor: TEXT,
        // Canvas cannot read CSS variables; take the resolved IBM Plex family from the DOM.
        fontFamily: getComputedStyle(containerRef.current).fontFamily
      },
      grid: {
        vertLines: { color: GRID },
        horzLines: { color: GRID }
      },
      localization: { priceFormatter: (price: number) => formatPrice(price) },
      timeScale: { timeVisible: true, secondsVisible: false, borderColor: BORDER },
      rightPriceScale: { borderColor: BORDER }
    });
    const priceSeries = chart.addSeries(CandlestickSeries, {
      upColor: UP,
      downColor: DOWN,
      wickUpColor: UP,
      wickDownColor: DOWN,
      borderVisible: false
    });
    const volumeSeries = chart.addSeries(HistogramSeries, {
      priceFormat: { type: "volume" },
      priceScaleId: "",
      lastValueVisible: false,
      priceLineVisible: false
    });
    volumeSeries.priceScale().applyOptions({ scaleMargins: { top: 0.82, bottom: 0 } });

    chartRef.current = chart;
    priceSeriesRef.current = priceSeries;
    volumeSeriesRef.current = volumeSeries;
    return () => {
      chart.remove();
      chartRef.current = null;
      priceSeriesRef.current = null;
      volumeSeriesRef.current = null;
    };
  }, []);

  useEffect(() => {
    // lightweight-charts requires strictly ascending, unique timestamps.
    const rows = candles
      .map((candle) => ({ ...candle, time: Math.floor(Date.parse(candle.openTime) / 1000) as UTCTimestamp }))
      .sort((a, b) => a.time - b.time)
      .filter((row, index, all) => index === 0 || row.time !== all[index - 1].time);
    priceSeriesRef.current?.setData(
      rows.map(({ time, open, high, low, close }) => ({ time, open, high, low, close }))
    );
    volumeSeriesRef.current?.setData(
      rows.map(({ time, open, close, volume }) => ({
        time,
        value: volume,
        color: close >= open ? UP_FADED : DOWN_FADED
      }))
    );
    chartRef.current?.timeScale().fitContent();
  }, [candles]);

  return <div className={cn("h-72 w-full", className)} ref={containerRef} />;
}
