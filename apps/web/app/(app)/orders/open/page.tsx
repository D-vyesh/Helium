import { PageHeader } from "@/components/layout/app-shell";
import { OrdersNav } from "@/features/trading/components/orders-nav";
import { OpenOrders } from "@/features/trading/components/trading-panels";

export const metadata = { title: "Open orders" };

export default function OpenOrdersPage() {
  return (
    <>
      <PageHeader title="Orders" detail="Working orders stay on the book until they fill, expire or you cancel them." />
      <OrdersNav />
      <OpenOrders />
    </>
  );
}