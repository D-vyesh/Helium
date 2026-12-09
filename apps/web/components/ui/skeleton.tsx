import { cn } from "@/lib/utils/cn";
import type { HTMLAttributes } from "react";

export function Skeleton({ className, ...props }: HTMLAttributes<HTMLDivElement>) {
  return (
    <div
      aria-hidden
      className={cn(
        "rounded-sm bg-[linear-gradient(90deg,rgb(150_170_210/0.05),rgb(150_170_210/0.12),rgb(150_170_210/0.05))] bg-[length:200%_100%] animate-shimmer",
        className
      )}
      {...props}
    />
  );
}
