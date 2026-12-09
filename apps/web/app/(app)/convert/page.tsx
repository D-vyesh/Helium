import { PageHeader } from "@/components/layout/app-shell";
import { ConvertPanel } from "@/features/convert/components/convert-panel";

export const metadata = { title: "Convert" };

export default function ConvertPage() {
  return (
    <>
      <PageHeader detail="Swap one asset for another at the current market price." title="Convert" />
      <ConvertPanel />
    </>
  );
}
