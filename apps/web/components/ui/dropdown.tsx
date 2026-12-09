"use client";

import { cn } from "@/lib/utils/cn";
import * as DropdownPrimitive from "@radix-ui/react-dropdown-menu";
import type { ButtonHTMLAttributes, ReactNode } from "react";

/** Menu with keyboard navigation, outside-click and Escape handling (Radix). */
export function Dropdown({
  label,
  children,
  triggerClassName,
  align = "end",
  ariaLabel
}: Readonly<{
  label: ReactNode;
  children: ReactNode;
  triggerClassName?: string;
  align?: "start" | "center" | "end";
  ariaLabel?: string;
}>) {
  return (
    <DropdownPrimitive.Root>
      <DropdownPrimitive.Trigger
        aria-label={ariaLabel}
        className={cn(
          "inline-flex h-9 items-center gap-2 rounded-md border border-border bg-white/[0.04] px-3 text-sm font-medium text-pearl outline-none transition hover:bg-white/[0.08] focus-visible:ring-2 focus-visible:ring-ion/40",
          triggerClassName
        )}
      >
        {label}
      </DropdownPrimitive.Trigger>
      <DropdownPrimitive.Portal>
        <DropdownPrimitive.Content align={align} className="glass z-50 min-w-52 rounded-md p-1 animate-scale-in" sideOffset={8}>
          {children}
        </DropdownPrimitive.Content>
      </DropdownPrimitive.Portal>
    </DropdownPrimitive.Root>
  );
}

export function DropdownItem({
  className,
  onClick,
  children,
  tone = "neutral",
  disabled
}: Readonly<Pick<ButtonHTMLAttributes<HTMLButtonElement>, "className" | "onClick" | "children" | "disabled"> & { tone?: "neutral" | "danger" }>) {
  return (
    <DropdownPrimitive.Item
      className={cn(
        "flex h-9 cursor-default select-none items-center gap-2 rounded-sm px-3 text-sm outline-none transition [&_svg]:h-4 [&_svg]:w-4",
        tone === "danger" ? "text-sell data-[highlighted]:bg-sell/10" : "text-mist data-[highlighted]:bg-white/[0.07] data-[highlighted]:text-pearl",
        "data-[disabled]:opacity-40",
        className
      )}
      disabled={disabled}
      onSelect={(event) => onClick?.(event as unknown as React.MouseEvent<HTMLButtonElement>)}
    >
      {children}
    </DropdownPrimitive.Item>
  );
}

export function DropdownLabel({ children }: Readonly<{ children: ReactNode }>) {
  return <DropdownPrimitive.Label className="px-3 pb-1 pt-2 text-micro text-mist/80">{children}</DropdownPrimitive.Label>;
}

export function DropdownSeparator() {
  return <DropdownPrimitive.Separator className="my-1 h-px bg-border/80" />;
}

/** Toggle item that keeps the menu open, for multi-select lists such as chart indicators. */
export function DropdownCheckboxItem({
  checked,
  onCheckedChange,
  children,
  detail
}: Readonly<{ checked: boolean; onCheckedChange: (checked: boolean) => void; children: ReactNode; detail?: ReactNode }>) {
  return (
    <DropdownPrimitive.CheckboxItem
      checked={checked}
      className="flex cursor-default select-none items-start gap-2.5 rounded-sm px-3 py-2 text-sm text-mist outline-none transition data-[highlighted]:bg-white/[0.07] data-[highlighted]:text-pearl data-[state=checked]:text-pearl"
      onCheckedChange={onCheckedChange}
      onSelect={(event) => event.preventDefault()}
    >
      <span
        aria-hidden
        className={cn(
          "mt-0.5 grid h-4 w-4 shrink-0 place-items-center rounded-[4px] border text-[10px] leading-none",
          checked ? "border-ion bg-ion text-canvas" : "border-border"
        )}
      >
        {checked ? "✓" : ""}
      </span>
      <span className="min-w-0">
        <span className="block">{children}</span>
        {detail ? <span className="mt-0.5 block text-xs text-mist/80">{detail}</span> : null}
      </span>
    </DropdownPrimitive.CheckboxItem>
  );
}
