"use client";

import { cn } from "@/lib/utils/cn";
import * as SwitchPrimitive from "@radix-ui/react-switch";
import { useId, type ReactNode } from "react";

export function Switch({
  checked,
  onCheckedChange,
  label,
  description,
  disabled,
  className
}: Readonly<{
  checked: boolean;
  onCheckedChange: (checked: boolean) => void;
  label: ReactNode;
  description?: ReactNode;
  disabled?: boolean;
  className?: string;
}>) {
  const id = useId();
  return (
    <div className={cn("flex items-start justify-between gap-4", className)}>
      <label className="min-w-0 cursor-pointer" htmlFor={id}>
        <span className="block text-sm text-pearl">{label}</span>
        {description ? <span className="mt-0.5 block text-xs text-mist">{description}</span> : null}
      </label>
      <SwitchPrimitive.Root
        checked={checked}
        className={cn(
          "well relative inline-flex h-6 w-11 shrink-0 cursor-pointer items-center rounded-full transition-colors",
          "data-[state=checked]:border-ion/50 data-[state=checked]:bg-ion/25 disabled:cursor-not-allowed disabled:opacity-50"
        )}
        disabled={disabled}
        id={id}
        onCheckedChange={onCheckedChange}
      >
        <SwitchPrimitive.Thumb className="block h-4 w-4 translate-x-1 rounded-full bg-mist shadow-[0_1px_2px_rgb(0_0_0/0.5)] transition-transform data-[state=checked]:translate-x-6 data-[state=checked]:bg-pearl" />
      </SwitchPrimitive.Root>
    </div>
  );
}
