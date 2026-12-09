import { PageHeader } from "@/components/layout/app-shell";
import { DepositPanel } from "@/features/wallet/components/wallet-panels";

export const metadata = { title: "Deposit" };

export default async function DepositPage({ searchParams }: Readonly<{ searchParams: Promise<{ asset?: string }> }>) {
  const { asset } = await searchParams;
  return (
    <>
      <PageHeader detail="Send crypto from another wallet or exchange to your Helium address." title="Deposit" />
      <DepositPanel initialAsset={asset} />
    </>
  );
}
