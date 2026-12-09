import { PageHeader } from "@/components/layout/app-shell";
import { MarketTable } from "@/features/market-data/components/market-table";

export const metadata = { title: "Markets" };

export default function MarketsPage() {
  return (
    <>
      <PageHeader title="Markets" detail="Spot pairs quoted in USDT. Prices update every few seconds." />
      <MarketTable searchable />
    </>
  );
}
