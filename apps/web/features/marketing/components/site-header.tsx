"use client";

import { HeliumWordmark } from "@/components/brand/helium-mark";
import { ButtonLink } from "@/components/ui/button";
import { useAuthStore } from "@/features/auth/store";
import { cn } from "@/lib/utils/cn";
import Link from "next/link";
import { useEffect, useState } from "react";

const LINKS = [
  { href: "#markets", label: "Markets" },
  { href: "#terminal", label: "Terminal" },
  { href: "#security", label: "Security" },
  { href: "#api", label: "API" }
] as const;

export function SiteHeader() {
  const user = useAuthStore((state) => state.user);
  // The session profile is persisted in localStorage; wait for mount so server and client render the same first frame.
  const [mounted, setMounted] = useState(false);
  const [scrolled, setScrolled] = useState(false);

  useEffect(() => {
    setMounted(true);
    const onScroll = () => setScrolled(window.scrollY > 8);
    onScroll();
    window.addEventListener("scroll", onScroll, { passive: true });
    return () => window.removeEventListener("scroll", onScroll);
  }, []);

  return (
    <header className={cn("sticky top-0 z-40 transition-[background-color,border-color] duration-200", scrolled ? "glass border-b border-white/[0.06]" : "border-b border-transparent")}>
      <div className="mx-auto flex h-16 max-w-[1200px] items-center gap-6 px-5 sm:px-8">
        <Link aria-label="Helium home" className="rounded-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring" href="/">
          <HeliumWordmark />
        </Link>
        <nav aria-label="Sections" className="hidden items-center gap-1 md:flex">
          {LINKS.map((link) => (
            <a className="rounded-md px-3 py-2 text-sm text-mist transition-colors hover:text-pearl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring" href={link.href} key={link.href}>
              {link.label}
            </a>
          ))}
        </nav>
        <div className="ml-auto flex items-center gap-2">
          {mounted && user ? (
            <ButtonLink href="/dashboard" size="sm">
              Go to overview
            </ButtonLink>
          ) : (
            <>
              <ButtonLink className="max-sm:hidden" href="/login" size="sm" variant="ghost">
                Log in
              </ButtonLink>
              <ButtonLink href="/signup" size="sm">
                Create account
              </ButtonLink>
            </>
          )}
        </div>
      </div>
    </header>
  );
}
