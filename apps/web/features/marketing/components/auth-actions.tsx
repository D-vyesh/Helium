"use client";

import { ButtonLink } from "@/components/ui/button";
import { useSessionStatus } from "@/features/auth/use-session-status";
import Link from "next/link";

export function MarketingHeroActions() {
  const { isAuthenticated } = useSessionStatus();

  return (
    <div className="mt-9 flex flex-wrap gap-3">
      {isAuthenticated ? (
        <ButtonLink href="/dashboard" size="lg">
          Go to overview
        </ButtonLink>
      ) : (
        <ButtonLink href="/signup" size="lg">
          Create account
        </ButtonLink>
      )}
      <ButtonLink href="#markets" size="lg" variant="secondary">
        See live markets
      </ButtonLink>
    </div>
  );
}

export function MarketingClosingCta() {
  const { isAuthenticated } = useSessionStatus();

  return (
    <div className="flex flex-col gap-6 md:flex-row md:items-center md:justify-between">
      {isAuthenticated ? (
        <>
          <div>
            <h2 className="text-title-lg font-semibold text-pearl sm:text-display-md">Your account is ready to trade.</h2>
            <p className="mt-2 text-sm text-mist">Review your balances and open orders on the overview page, or head straight to the terminal.</p>
          </div>
          <ButtonLink className="shrink-0" href="/dashboard" size="lg">
            Go to overview
          </ButtonLink>
        </>
      ) : (
        <>
          <div>
            <h2 className="text-title-lg font-semibold text-pearl sm:text-display-md">Open an account in a couple of minutes.</h2>
            <p className="mt-2 text-sm text-mist">All you need is an email address. Verify it, then add two-step verification from Settings.</p>
          </div>
          <ButtonLink className="shrink-0" href="/signup" size="lg">
            Create account
          </ButtonLink>
        </>
      )}
    </div>
  );
}

export function MarketingFooterAuthLinks() {
  const { isAuthenticated } = useSessionStatus();

  if (isAuthenticated) {
    return (
      <>
        <Link className="text-mist hover:text-pearl" href="/dashboard">
          Overview
        </Link>
        <Link className="text-mist hover:text-pearl" href="/settings">
          Settings
        </Link>
      </>
    );
  }

  return (
    <>
      <Link className="text-mist hover:text-pearl" href="/login">
        Log in
      </Link>
      <Link className="text-mist hover:text-pearl" href="/signup">
        Create account
      </Link>
    </>
  );
}
