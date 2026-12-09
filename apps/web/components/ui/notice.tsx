import { cn } from "@/lib/utils/cn";
import { AlertTriangle, CheckCircle2, Info, XCircle } from "lucide-react";
import type { ReactNode } from "react";

const TONES = {
  info: { icon: Info, className: "border-ion/25 bg-ion/[0.07] text-ion" },
  success: { icon: CheckCircle2, className: "border-buy/25 bg-buy/[0.07] text-buy" },
  warning: { icon: AlertTriangle, className: "border-warning/30 bg-warning/[0.07] text-warning" },
  danger: { icon: XCircle, className: "border-sell/30 bg-sell/[0.07] text-sell" }
} as const;

/** Inline status message. Body text stays pearl for contrast; only the icon and title carry the tone. */
export function Notice({
  tone = "info",
  title,
  children,
  className
}: Readonly<{ tone?: keyof typeof TONES; title?: ReactNode; children?: ReactNode; className?: string }>) {
  const { icon: Icon, className: toneClass } = TONES[tone];
  return (
    <div className={cn("flex gap-3 rounded-md border px-3.5 py-3 text-sm", toneClass, className)} role={tone === "danger" ? "alert" : "status"}>
      <Icon aria-hidden className="mt-0.5 h-4 w-4 shrink-0" />
      <div className="min-w-0 space-y-1">
        {title ? <p className="font-medium">{title}</p> : null}
        {children ? <div className="text-pearl/85">{children}</div> : null}
      </div>
    </div>
  );
}
