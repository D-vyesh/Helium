import { cn } from "@/lib/utils/cn";
import type { HTMLAttributes, ReactNode } from "react";

type Elevation = "flat" | "panel" | "raised";

const elevationClass: Record<Elevation, string> = {
  flat: "border border-border/80 bg-white/[0.02]",
  panel: "panel",
  raised: "panel-raised"
};

export function Card({ className, elevation = "panel", ...props }: HTMLAttributes<HTMLDivElement> & { elevation?: Elevation }) {
  return <div className={cn(elevationClass[elevation], "rounded-lg", className)} {...props} />;
}

export function CardHeader({
  className,
  actions,
  children,
  ...props
}: HTMLAttributes<HTMLDivElement> & { actions?: ReactNode }) {
  return (
    <div className={cn("flex min-h-12 items-center justify-between gap-3 border-b border-border/70 px-4 py-3", className)} {...props}>
      <div className="min-w-0">{children}</div>
      {actions ? <div className="flex shrink-0 items-center gap-2">{actions}</div> : null}
    </div>
  );
}

export function CardTitle({ className, ...props }: HTMLAttributes<HTMLHeadingElement>) {
  return <h2 className={cn("text-sm font-semibold tracking-[-0.005em] text-pearl", className)} {...props} />;
}

export function CardDescription({ className, ...props }: HTMLAttributes<HTMLParagraphElement>) {
  return <p className={cn("mt-0.5 text-xs text-mist", className)} {...props} />;
}

export function CardContent({ className, ...props }: HTMLAttributes<HTMLDivElement>) {
  return <div className={cn("p-4", className)} {...props} />;
}
