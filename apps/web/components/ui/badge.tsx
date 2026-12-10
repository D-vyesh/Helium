import { cn } from "@/lib/utils/cn";
import type { HTMLAttributes } from "react";

const toneClass = {
  neutral: "border-border bg-white/[0.04] text-mist",
  success: "border-buy/30 bg-buy/10 text-buy",
  danger: "border-sell/30 bg-sell/10 text-sell",
  warning: "border-warning/30 bg-warning/10 text-warning",
  info: "border-ion/30 bg-ion/10 text-ion"
};

export type BadgeTone = keyof typeof toneClass;

export function Badge({
  className,
  tone = "neutral",
  dot = false,
  children,
  ...props
}: HTMLAttributes<HTMLSpanElement> & { tone?: BadgeTone; dot?: boolean }) {
  return (
    <span
      className={cn(
        "inline-flex h-6 items-center gap-1.5 whitespace-nowrap rounded-full border px-2.5 text-micro font-medium",
        toneClass[tone],
        className
      )}
      {...props}
    >
      {dot ? <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-current" /> : null}
      {children}
    </span>
  );
}

/** Maps backend status strings to a tone, so every table reads the same way. */
export function statusTone(status: string | null | undefined): BadgeTone {
  const value = String(status ?? "").toUpperCase();
  if (["FILLED", "CONFIRMED", "POSTED", "POSTED_TO_LEDGER", "SETTLED", "ACTIVE", "ENABLED", "SUCCESS", "CLEAN", "BROADCASTED", "OPEN", "LIVE", "HEALTHY"].includes(value)) {
    return "success";
  }
  if (["REJECTED", "FAILED", "CANCELLED", "EXPIRED", "REVOKED", "DISCREPANCY", "HALTED", "SUSPENDED", "LOCKED", "HIGH", "CRITICAL", "BUILD_FAILED", "SIGN_FAILED", "BROADCAST_FAILED", "REVERTED_ON_CHAIN", "UNAVAILABLE"].includes(value)) {
    return value === "CANCELLED" || value === "EXPIRED" ? "neutral" : "danger";
  }
  if (["PARTIALLY_FILLED", "PENDING", "REQUESTED", "DETECTED", "APPROVED", "VALIDATING", "WAITING_SIGN", "BUILDING_TRANSACTION", "TRANSACTION_BUILT", "WAITING_SIGNER", "SIGNING", "AWAITING_OFFLINE_SIGNATURE", "SIGNED", "WAITING_BROADCAST", "BROADCASTING", "CONFIRMING", "PENDING_CONFIRMATIONS", "CONFIRMATION_FAILED", "REORG_DETECTED", "CHAIN_REVIEW_REQUIRED", "STOP_PENDING", "AUCTION", "CANCEL_REQUESTED", "MEDIUM", "EMAIL_UNVERIFIED", "DEGRADED"].includes(value)) {
    return "warning";
  }
  return "neutral";
}
