import { PageHeader } from "@/components/layout/app-shell";
import { ReconciliationDashboard } from "@/features/admin/components/reconciliation-dashboard";

export const metadata = { title: "Reconciliation" };

export default function ReconciliationPage() {
  return (
    <>
      <PageHeader title="Reconciliation" detail="Ledger, wallet, chain, trading and matching balances checked against each other." />
      <ReconciliationDashboard />
    </>
  );
}