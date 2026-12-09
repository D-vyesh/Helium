"use client";

import { cn } from "@/lib/utils/cn";
import * as TabsPrimitive from "@radix-ui/react-tabs";
import { useEffect, useRef, type ReactNode } from "react";

export type TabItem = { value: string; label: ReactNode; content: ReactNode; badge?: ReactNode };

/**
 * Underline tabs for page sections. Controlled when `value` is given (e.g. to
 * sync with the URL), otherwise uncontrolled.
 */
export function Tabs({
  tabs,
  defaultValue,
  value,
  onValueChange,
  className,
  listClassName,
  label = "Sections"
}: Readonly<{
  tabs: TabItem[];
  defaultValue?: string;
  value?: string;
  onValueChange?: (value: string) => void;
  className?: string;
  listClassName?: string;
  label?: string;
}>) {
  const listRef = useRef<HTMLDivElement>(null);
  // On narrow screens the tab strip scrolls; keep the selected tab in view.
  useEffect(() => {
    const active = listRef.current?.querySelector<HTMLElement>('[data-state="active"]');
    const list = listRef.current;
    if (!active || !list || list.scrollWidth <= list.clientWidth) return;
    list.scrollLeft = active.offsetLeft - (list.clientWidth - active.offsetWidth) / 2;
  }, [value]);
  return (
    <TabsPrimitive.Root
      className={className}
      defaultValue={value === undefined ? (defaultValue ?? tabs[0]?.value) : undefined}
      onValueChange={onValueChange}
      value={value}
    >
      <TabsPrimitive.List
        aria-label={label}
        ref={listRef}
        className={cn("relative flex gap-1 overflow-x-auto border-b border-border/80 [scrollbar-width:none]", listClassName)}
      >
        {tabs.map((tab) => (
          <TabsPrimitive.Trigger
            className={cn(
              "relative inline-flex h-10 shrink-0 items-center gap-2 px-3 text-sm font-medium text-mist outline-none transition hover:text-pearl",
              "focus-visible:text-pearl data-[state=active]:text-pearl",
              "after:absolute after:inset-x-3 after:-bottom-px after:h-0.5 after:rounded-full after:bg-transparent data-[state=active]:after:bg-pearl"
            )}
            key={tab.value}
            value={tab.value}
          >
            {tab.label}
            {tab.badge}
          </TabsPrimitive.Trigger>
        ))}
      </TabsPrimitive.List>
      {tabs.map((tab) => (
        <TabsPrimitive.Content className="pt-5 outline-none" key={tab.value} value={tab.value}>
          {tab.content}
        </TabsPrimitive.Content>
      ))}
    </TabsPrimitive.Root>
  );
}
