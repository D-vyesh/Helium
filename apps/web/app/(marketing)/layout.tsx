import { HeliumWordmark } from "@/components/brand/helium-mark";
import { SiteHeader } from "@/features/marketing/components/site-header";
import Link from "next/link";
import type { ReactNode } from "react";

export default function MarketingLayout({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <div className="flex min-h-dvh flex-col">
      <a
        className="sr-only z-50 rounded-md bg-pearl px-3 py-2 text-sm font-medium text-canvas focus:not-sr-only focus:fixed focus:left-4 focus:top-3"
        href="#main"
      >
        Skip to content
      </a>
      <SiteHeader />
      <main className="flex-1" id="main">
        {children}
      </main>
      <footer className="border-t border-white/[0.06]">
        <div className="mx-auto grid max-w-[1200px] gap-8 px-5 py-12 sm:px-8 md:grid-cols-[minmax(0,1fr)_auto]">
          <div className="max-w-md space-y-4">
            <HeliumWordmark />
            <p className="text-xs leading-relaxed text-mist">
              Crypto prices can move sharply in minutes. Only trade with money you can afford to lose, and keep your sign-in details and
              authenticator to yourself.
            </p>
          </div>
          <nav aria-label="Footer" className="grid grid-cols-2 gap-x-12 gap-y-2.5 text-sm sm:grid-cols-3">
            <Link className="text-mist hover:text-pearl" href="/#markets">
              Markets
            </Link>
            <Link className="text-mist hover:text-pearl" href="/trade">
              Trade
            </Link>
            <Link className="text-mist hover:text-pearl" href="/#security">
              Security
            </Link>
            <Link className="text-mist hover:text-pearl" href="/#api">
              API
            </Link>
            <Link className="text-mist hover:text-pearl" href="/login">
              Log in
            </Link>
            <Link className="text-mist hover:text-pearl" href="/signup">
              Create account
            </Link>
          </nav>
        </div>
      </footer>
    </div>
  );
}
