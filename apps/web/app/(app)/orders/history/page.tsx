import { PageHeader } from "@/components/layout/app-shell";
import { OrdersNav } from "@/features/trading/components/orders-nav";
import { OrderHistory } from "@/features/trading/components/trading-panels";

export const metadata = { title: "Order history" };

export default function OrderHistoryPage() {
  return (
    <>
      <PageHeader title="Orders" detail="Every order you have placed, including filled, cancelled and rejected ones." />
      <OrdersNav />
      <OrderHistory />
    </>
  );
}