"use client";

import { cn } from "@/lib/utils/cn";
import Link from "next/link";
import { usePathname } from "next/navigation";

const LINKS = [
  { href: "/orders/open", label: "Open orders" },
  { href: "/orders/history", label: "Order history" },
  { href: "/trades/history", label: "Trade history" }
] as const;

export function OrdersNav() {
  const pathname = usePathname();
  return (
    <nav aria-label="Orders" className="mb-5 flex gap-1 overflow-x-auto border-b border-border/70">
      {LINKS.map((link) => {
        const active = pathname === link.href;
        return (
          <Link
            aria-current={active ? "page" : undefined}
            className={cn(
              "relative whitespace-nowrap px-3 pb-3 pt-1 text-sm font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
              active ? "text-pearl" : "text-mist hover:text-pearl"
            )}
            href={link.href}
            key={link.href}
          >
            {link.label}
            {active ? <span aria-hidden className="absolute inset-x-3 -bottom-px h-0.5 rounded-full bg-ion" /> : null}
          </Link>
        );
      })}
    </nav>
  );
}