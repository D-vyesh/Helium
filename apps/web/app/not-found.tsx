import { HeliumMark } from "@/components/brand/helium-mark";
import { ButtonLink } from "@/components/ui/button";

export default function NotFound() {
  return (
    <main className="grid min-h-dvh place-items-center px-5">
      <div className="text-center">
        <HeliumMark className="mx-auto h-12 w-12" />
        <p className="num mt-6 text-display-lg text-pearl">404</p>
        <h1 className="mt-2 text-title-lg text-pearl">There&apos;s no page at this address</h1>
        <p className="mt-2 text-sm text-mist">Check the link, or head to the markets.</p>
        <div className="mt-6 flex justify-center gap-2">
          <ButtonLink href="/#markets">View markets</ButtonLink>
          <ButtonLink href="/" variant="secondary">
            Home
          </ButtonLink>
        </div>
      </div>
    </main>
  );
}
