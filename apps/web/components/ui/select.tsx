"use client";

import { cn } from "@/lib/utils/cn";
import * as SelectPrimitive from "@radix-ui/react-select";
import { Check, ChevronDown } from "lucide-react";
import type { ReactNode } from "react";

export type SelectOption = { value: string; label: ReactNode; disabled?: boolean };

export function Select({
  value,
  onValueChange,
  options,
  placeholder,
  label,
  id,
  className,
  size = "md",
  disabled
}: Readonly<{
  value: string | undefined;
  onValueChange: (value: string) => void;
  options: SelectOption[];
  placeholder?: string;
  label?: string;
  id?: string;
  className?: string;
  size?: "sm" | "md";
  disabled?: boolean;
}>) {
  return (
    <SelectPrimitive.Root disabled={disabled} onValueChange={onValueChange} value={value}>
      <SelectPrimitive.Trigger
        aria-label={label}
        className={cn(
          "well inline-flex w-full items-center justify-between gap-2 rounded-md px-3 text-left text-pearl outline-none transition",
          "focus:border-ion/70 focus:ring-2 focus:ring-ion/20 data-[placeholder]:text-mist/70 disabled:opacity-50",
          size === "sm" ? "h-8 text-xs" : "h-10 text-sm",
          className
        )}
        id={id}
      >
        <SelectPrimitive.Value placeholder={placeholder} />
        <SelectPrimitive.Icon>
          <ChevronDown aria-hidden className="h-4 w-4 text-mist" />
        </SelectPrimitive.Icon>
      </SelectPrimitive.Trigger>
      <SelectPrimitive.Portal>
        <SelectPrimitive.Content
          className="glass z-50 max-h-80 min-w-[var(--radix-select-trigger-width)] overflow-hidden rounded-md animate-scale-in"
          position="popper"
          sideOffset={6}
        >
          <SelectPrimitive.Viewport className="p-1">
            {options.map((option) => (
              <SelectPrimitive.Item
                className="relative flex h-9 cursor-default select-none items-center rounded-sm pl-8 pr-3 text-sm text-mist outline-none data-[disabled]:opacity-40 data-[highlighted]:bg-white/[0.07] data-[highlighted]:text-pearl data-[state=checked]:text-pearl"
                disabled={option.disabled}
                key={option.value}
                value={option.value}
              >
                <SelectPrimitive.ItemIndicator className="absolute left-2.5">
                  <Check aria-hidden className="h-3.5 w-3.5 text-ion" />
                </SelectPrimitive.ItemIndicator>
                <SelectPrimitive.ItemText>{option.label}</SelectPrimitive.ItemText>
              </SelectPrimitive.Item>
            ))}
          </SelectPrimitive.Viewport>
        </SelectPrimitive.Content>
      </SelectPrimitive.Portal>
    </SelectPrimitive.Root>
  );
}
