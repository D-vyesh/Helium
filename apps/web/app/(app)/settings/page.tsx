import { PageHeader } from "@/components/layout/app-shell";
import { Skeleton } from "@/components/ui/skeleton";
import { SettingsPanel } from "@/features/settings/components/settings-panels";
import { Suspense } from "react";

export const metadata = { title: "Settings" };

export default function SettingsPage() {
  return (
    <>
      <PageHeader title="Settings" />
      <Suspense fallback={<Skeleton className="h-96 rounded-lg" />}>
        <SettingsPanel />
      </Suspense>
    </>
  );
}