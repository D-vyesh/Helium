import { cn } from "@/lib/utils/cn";
import { useId } from "react";

/**
 * Lightweight SVG area line for small price previews (hero, cards).
 * The full chart uses lightweight-charts; this stays dependency-free.
 */
export function PriceArea({ values, className, label }: Readonly<{ values: number[]; className?: string; label?: string }>) {
  const id = useId();
  if (values.length < 2) {
    return <div aria-hidden className={cn("h-24 w-full", className)} />;
  }
  const min = Math.min(...values);
  const max = Math.max(...values);
  const span = max - min || 1;
  const width = 300;
  const height = 100;
  const points = values.map((value, index) => [(index / (values.length - 1)) * width, height - 6 - ((value - min) / span) * (height - 14)] as const);
  const line = points.map(([x, y], index) => `${index === 0 ? "M" : "L"}${x.toFixed(2)},${y.toFixed(2)}`).join(" ");
  const area = `${line} L${width},${height} L0,${height} Z`;
  const rising = values[values.length - 1] >= values[0];
  const stroke = rising ? "hsl(var(--buy))" : "hsl(var(--sell))";
  const [lastX, lastY] = points[points.length - 1];
  return (
    <div className={cn("relative h-24 w-full", className)}>
      <svg aria-label={label} className="h-full w-full overflow-visible" preserveAspectRatio="none" role={label ? "img" : undefined} viewBox={`0 0 ${width} ${height}`}>
        <defs>
          <linearGradient id={`${id}-fill`} x1="0" x2="0" y1="0" y2="1">
            <stop offset="0%" stopColor={stroke} stopOpacity="0.22" />
            <stop offset="100%" stopColor={stroke} stopOpacity="0" />
          </linearGradient>
        </defs>
        <path d={area} fill={`url(#${id}-fill)`} />
        <path d={line} fill="none" stroke={stroke} strokeLinejoin="round" strokeWidth="1.75" vectorEffect="non-scaling-stroke" />
      </svg>
      <span
        aria-hidden
        className="absolute h-2 w-2 -translate-x-1/2 -translate-y-1/2 rounded-full"
        style={{ left: `${(lastX / width) * 100}%`, top: `${(lastY / height) * 100}%`, background: stroke, boxShadow: `0 0 0 3px color-mix(in srgb, ${stroke} 25%, transparent)` }}
      />
    </div>
  );
}
