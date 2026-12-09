import { cn } from "@/lib/utils/cn";

/**
 * Credit for TradingView Lightweight Charts. Its licence asks for a link to
 * tradingview.com on every page that shows a chart. This link replaces the logo
 * the library would otherwise draw on the plot (see THIRD_PARTY_NOTICES.md).
 */
export function ChartCredit({ className }: Readonly<{ className?: string }>) {
  return (
    <a
      className={cn(
        "shrink-0 rounded-sm text-[0.6875rem] text-mist transition-colors hover:text-pearl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
        className
      )}
      href="https://www.tradingview.com/"
      rel="noopener noreferrer"
      target="_blank"
    >
      Charts by TradingView<span className="sr-only"> (opens in a new tab)</span>
    </a>
  );
}
