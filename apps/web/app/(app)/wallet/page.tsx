import { PageHeader } from "@/components/layout/app-shell";
import { ButtonLink } from "@/components/ui/button";
import { TransferHistory, WalletOverview } from "@/features/wallet/components/wallet-panels";
import { ArrowDownToLine, ArrowUpFromLine } from "lucide-react";

export const metadata = { title: "Wallet" };

export default function WalletPage() {
  return (
    <>
      <PageHeader
        actions={
          <>
            <ButtonLink href="/wallet/deposit">
              <ArrowDownToLine aria-hidden />
              Deposit
            </ButtonLink>
            <ButtonLink href="/wallet/withdraw" variant="secondary">
              <ArrowUpFromLine aria-hidden />
              Withdraw
            </ButtonLink>
          </>
        }
        detail="What you hold, what it is worth and every transfer in and out."
        title="Wallet"
      />
      <div className="space-y-5">
        <WalletOverview />
        <TransferHistory />
      </div>
    </>
  );
}
