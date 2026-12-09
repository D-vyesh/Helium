"use client";

import { errorMessage } from "@/lib/api/errors";
import { cn } from "@/lib/utils/cn";
import { AlertTriangle, Inbox } from "lucide-react";
import type { ReactNode } from "react";
import { Button } from "./button";
import { Skeleton } from "./skeleton";

export function LoadingState({ label = "Loading", rows = 3, className }: Readonly<{ label?: string; rows?: number; className?: string }>) {
  return (
    <div aria-busy="true" className={cn("panel space-y-3 rounded-lg p-4", className)} role="status">
      <Skeleton className="h-4 w-32" />
      {Array.from({ length: rows }, (_, index) => (
        <Skeleton className="h-9 w-full" key={index} />
      ))}
      <span className="sr-only">{label}</span>
    </div>
  );
}

/** Empty screens invite the next action instead of just reporting absence. */
export function EmptyState({
  title,
  detail,
  action,
  icon,
  className,
  framed = true
}: Readonly<{ title: string; detail?: ReactNode; action?: ReactNode; icon?: ReactNode; className?: string; framed?: boolean }>) {
  return (
    <div className={cn(framed && "rounded-lg border border-dashed border-border", "flex flex-col items-center px-6 py-10 text-center", className)}>
      <span className="mb-3 grid h-10 w-10 place-items-center rounded-full border border-border bg-white/[0.03] text-mist">
        {icon ?? <Inbox aria-hidden className="h-4 w-4" />}
      </span>
      <p className="text-sm font-medium text-pearl">{title}</p>
      {detail ? <p className="mt-1 max-w-sm text-sm text-mist">{detail}</p> : null}
      {action ? <div className="mt-4">{action}</div> : null}
    </div>
  );
}

export function ErrorState({
  title = "This didn't load",
  detail,
  error,
  onRetry,
  className
}: Readonly<{ title?: string; detail?: string; error?: unknown; onRetry?: () => void; className?: string }>) {
  const message = detail ?? (error !== undefined ? errorMessage(error) : undefined);
  return (
    <div className={cn("flex items-start gap-3 rounded-lg border border-sell/30 bg-sell/[0.06] p-4 text-sm", className)} role="alert">
      <AlertTriangle aria-hidden className="mt-0.5 h-4 w-4 shrink-0 text-sell" />
      <div className="min-w-0 flex-1">
        <p className="font-medium text-pearl">{title}</p>
        {message ? <p className="mt-1 break-words text-mist">{message}</p> : null}
        {onRetry ? (
          <Button className="mt-3" onClick={onRetry} size="sm" variant="secondary">
            Try again
          </Button>
        ) : null}
      </div>
    </div>
  );
}

export function FieldError({ message }: Readonly<{ message?: string }>) {
  if (!message) {
    return null;
  }
  return (
    <p className="mt-1 text-xs text-sell" role="alert">
      {message}
    </p>
  );
}
