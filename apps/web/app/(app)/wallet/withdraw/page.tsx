import { PageHeader } from "@/components/layout/app-shell";
import { Card, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { WithdrawalForm, WithdrawalHistory } from "@/features/wallet/components/wallet-panels";

export const metadata = { title: "Withdraw" };

export default async function WithdrawPage({ searchParams }: Readonly<{ searchParams: Promise<{ asset?: string }> }>) {
  const { asset } = await searchParams;
  return (
    <>
      <PageHeader detail="Every withdrawal is confirmed by email and your authenticator code before it leaves." title="Withdraw" />
      <div className="grid gap-5 lg:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]">
        <WithdrawalForm initialAsset={asset} />
        <Card>
          <CardHeader>
            <CardTitle>On its way</CardTitle>
            <CardDescription>Withdrawals that haven&apos;t reached the network yet.</CardDescription>
          </CardHeader>
          <WithdrawalHistory pendingOnly />
        </Card>
      </div>
    </>
  );
}
