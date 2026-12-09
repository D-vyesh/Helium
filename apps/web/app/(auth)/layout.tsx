import { EmissionSpectrum } from "@/components/brand/emission-spectrum";
import { HeliumWordmark } from "@/components/brand/helium-mark";
import Link from "next/link";
import type { ReactNode } from "react";

export default function AuthLayout({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <div className="grid min-h-dvh lg:grid-cols-[minmax(0,1fr)_minmax(0,1.1fr)]">
      <div className="flex min-h-dvh flex-col px-5 py-6 sm:px-10">
        <Link aria-label="Helium home" className="w-fit rounded-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring" href="/">
          <HeliumWordmark />
        </Link>
        <main className="flex flex-1 items-center justify-center py-10" id="main">
          <div className="w-full max-w-[400px]">{children}</div>
        </main>
        <footer className="flex flex-wrap gap-x-5 gap-y-2 text-xs text-mist/70">
          <Link className="hover:text-pearl" href="/#markets">
            Markets
          </Link>
          <Link className="hover:text-pearl" href="/">
            About Helium
          </Link>
        </footer>
      </div>

      <aside aria-label="About Helium" className="relative hidden p-3 lg:block">
        <div className="panel-raised relative flex h-full flex-col justify-between overflow-hidden rounded-xl px-12 pb-12 pt-16">
          <div
            aria-hidden
            className="pointer-events-none absolute inset-0"
            style={{
              background:
                "radial-gradient(60% 45% at 58% 62%, rgb(247 201 72 / 0.08), transparent 70%), radial-gradient(50% 40% at 25% 70%, rgb(61 139 255 / 0.08), transparent 70%)"
            }}
          />
          <div className="relative max-w-md">
            <p className="text-title-lg font-semibold text-pearl text-balance">Spot trading with the safeguards switched on.</p>
            <p className="mt-3 text-sm leading-relaxed text-mist text-pretty">
              Two-factor sign-in, an emailed confirmation for every withdrawal, and live order books on every pair.
            </p>
          </div>
          <div className="relative">
            <EmissionSpectrum animate className="h-[min(42vh,360px)]" />
            <p className="mt-6 max-w-sm text-xs leading-relaxed text-mist/80">
              Helium was first identified in 1868 from a yellow line at 587.6 nm in sunlight. Our mark is its emission spectrum.
            </p>
          </div>
        </div>
      </aside>
    </div>
  );
}
