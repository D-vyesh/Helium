import { PageHeader } from "@/components/layout/app-shell";
import { ExchangeDashboard } from "@/features/dashboard/components/dashboard-panels";

export const metadata = { title: "Overview" };

export default function DashboardPage() {
  return (
    <>
      <PageHeader title="Overview" />
      <ExchangeDashboard />
    </>
  );
}