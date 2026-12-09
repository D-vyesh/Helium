import { cn } from "@/lib/utils/cn";
import { formatPercent } from "@/lib/utils/format";
import { ArrowDownRight, ArrowUpRight } from "lucide-react";
import type { ReactNode } from "react";

/** Label above a figure. Figures use tabular numerals so columns align. */
export function Stat({
  label,
  value,
  detail,
  size = "md",
  className
}: Readonly<{ label: ReactNode; value: ReactNode; detail?: ReactNode; size?: "sm" | "md" | "lg"; className?: string }>) {
  return (
    <div className={cn("min-w-0", className)}>
      <p className="text-xs text-mist">{label}</p>
      <p
        className={cn(
          "num mt-1 truncate font-semibold text-pearl",
          size === "sm" && "text-sm",
          size === "md" && "text-lg tracking-[-0.01em]",
          size === "lg" && "text-display-md"
        )}
      >
        {value}
      </p>
      {detail ? <div className="mt-1 text-xs text-mist">{detail}</div> : null}
    </div>
  );
}

/** Label/value pair on one line, for summaries and receipts. */
export function MetricRow({ label, value, emphasis = false }: Readonly<{ label: ReactNode; value: ReactNode; emphasis?: boolean }>) {
  return (
    <div className="flex items-center justify-between gap-4 py-1 text-sm">
      <span className="text-mist">{label}</span>
      <span className={cn("num text-right", emphasis ? "font-semibold text-pearl" : "text-pearl/90")}>{value}</span>
    </div>
  );
}

/** Signed percentage coloured by direction. */
export function PriceChange({
  value,
  className,
  variant = "text"
}: Readonly<{ value: number | null | undefined; className?: string; variant?: "text" | "pill" }>) {
  if (value === null || value === undefined || Number.isNaN(value)) {
    return <span className={cn("text-mist", className)}>—</span>;
  }
  const up = value > 0;
  const down = value < 0;
  const Icon = up ? ArrowUpRight : ArrowDownRight;
  return (
    <span
      className={cn(
        "num inline-flex items-center gap-0.5 font-medium",
        up && "text-buy",
        down && "text-sell",
        !up && !down && "text-mist",
        variant === "pill" && "rounded-full px-2 py-0.5 text-xs",
        variant === "pill" && up && "bg-buy/10",
        variant === "pill" && down && "bg-sell/10",
        variant === "pill" && !up && !down && "bg-white/[0.05]",
        className
      )}
    >
      {up || down ? <Icon aria-hidden className="h-3.5 w-3.5" /> : null}
      {formatPercent(value)}
    </span>
  );
}

/** Tiny inline trend line for market rows. */
export function Sparkline({ values, className }: Readonly<{ values: number[]; className?: string }>) {
  if (values.length < 2) {
    return <span aria-hidden className={cn("block h-8 w-24", className)} />;
  }
  const min = Math.min(...values);
  const max = Math.max(...values);
  const span = max - min || 1;
  const points = values
    .map((value, index) => `${((index / (values.length - 1)) * 100).toFixed(2)},${(28 - ((value - min) / span) * 24).toFixed(2)}`)
    .join(" ");
  const rising = values[values.length - 1] >= values[0];
  return (
    <svg aria-hidden className={cn("h-8 w-24", className)} preserveAspectRatio="none" viewBox="0 0 100 30">
      <polyline
        fill="none"
        points={points}
        stroke={rising ? "hsl(var(--buy))" : "hsl(var(--sell))"}
        strokeLinejoin="round"
        strokeWidth="1.6"
        vectorEffect="non-scaling-stroke"
      />
    </svg>
  );
}
