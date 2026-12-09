import { PageHeader } from "@/components/layout/app-shell";
import { LoadingState } from "@/components/ui/state";
import { WithdrawalConfirm } from "@/features/wallet/components/withdrawal-confirm";
import { Suspense } from "react";

export const metadata = { title: "Confirm withdrawal" };

export default function ConfirmWithdrawalPage() {
  return (
    <>
      <PageHeader className="mx-auto max-w-lg" detail="Two quick checks before your funds leave Helium." title="Confirm withdrawal" />
      <Suspense fallback={<LoadingState className="mx-auto max-w-lg" label="Loading withdrawal" />}>
        <WithdrawalConfirm />
      </Suspense>
    </>
  );
}
