import { PageHeader } from "@/components/layout/app-shell";
import { AdminOverview } from "@/features/admin/components/admin-overview";

export const metadata = { title: "Admin" };

export default function AdminPage() {
  return (
    <>
      <PageHeader title="Admin" detail="Users, withdrawal approvals, markets and the audit trail." />
      <AdminOverview />
    </>
  );
}