"use client";

import { Button, ButtonLink } from "@/components/ui/button";
import { AlertTriangle } from "lucide-react";
import { useEffect } from "react";

export default function AppError({ error, reset }: Readonly<{ error: Error & { digest?: string }; reset: () => void }>) {
  useEffect(() => {
    console.error(error);
  }, [error]);

  return (
    <div className="grid min-h-[60vh] place-items-center">
      <div className="panel-raised w-full max-w-md rounded-xl p-7 text-center">
        <span className="mx-auto grid h-11 w-11 place-items-center rounded-full border border-sell/30 bg-sell/10 text-sell">
          <AlertTriangle aria-hidden className="h-5 w-5" />
        </span>
        <h1 className="mt-4 text-title-lg text-pearl">This page hit an error</h1>
        <p className="mt-2 text-sm text-mist">Your balances and orders are unaffected. Reload the page, or go back to the overview.</p>
        {error.digest ? <p className="mt-2 font-mono text-xs text-mist/70">Reference {error.digest}</p> : null}
        <div className="mt-6 flex justify-center gap-2">
          <Button onClick={reset}>Reload page</Button>
          <ButtonLink href="/dashboard" variant="secondary">
            Go to overview
          </ButtonLink>
        </div>
      </div>
    </div>
  );
}
