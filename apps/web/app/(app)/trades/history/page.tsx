import { PageHeader } from "@/components/layout/app-shell";
import { OrdersNav } from "@/features/trading/components/orders-nav";
import { TradeHistory } from "@/features/trading/components/trading-panels";

export const metadata = { title: "Trade history" };

export default function TradeHistoryPage() {
  return (
    <>
      <PageHeader title="Orders" detail="Each fill with its price, size and fee." />
      <OrdersNav />
      <TradeHistory />
    </>
  );
}