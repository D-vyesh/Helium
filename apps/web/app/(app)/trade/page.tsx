import { Skeleton } from "@/components/ui/skeleton";
import { TradingTerminal } from "@/features/trading/components/trading-terminal";
import { Suspense } from "react";

export const metadata = { title: "Trade" };

export default function TradePage() {
  return (
    <Suspense fallback={<Skeleton className="h-[70vh] rounded-lg" />}>
      <TradingTerminal />
    </Suspense>
  );
}