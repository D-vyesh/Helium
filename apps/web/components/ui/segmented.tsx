"use client";

import { cn } from "@/lib/utils/cn";
import type { ReactNode } from "react";

export type SegmentOption<T extends string> = {
  value: T;
  label: ReactNode;
  disabled?: boolean;
  /** Tone used when selected: "buy"/"sell" colour the segment for order sides. */
  tone?: "neutral" | "buy" | "sell";
};

/**
 * A single-choice control drawn as a recessed track with a raised thumb.
 * Uses radio semantics so arrow keys and screen readers behave as expected.
 */
export function SegmentedControl<T extends string>({
  value,
  onChange,
  options,
  label,
  size = "md",
  className
}: Readonly<{
  value: T;
  onChange: (value: T) => void;
  options: SegmentOption<T>[];
  label: string;
  size?: "sm" | "md";
  className?: string;
}>) {
  const move = (direction: 1 | -1) => {
    const enabled = options.filter((option) => !option.disabled);
    const index = enabled.findIndex((option) => option.value === value);
    const next = enabled[(index + direction + enabled.length) % enabled.length];
    if (next) onChange(next.value);
  };

  return (
    <div
      aria-label={label}
      className={cn("well inline-flex gap-1 rounded-md p-1", className)}
      onKeyDown={(event) => {
        if (event.key === "ArrowRight" || event.key === "ArrowDown") {
          event.preventDefault();
          move(1);
        }
        if (event.key === "ArrowLeft" || event.key === "ArrowUp") {
          event.preventDefault();
          move(-1);
        }
      }}
      role="radiogroup"
    >
      {options.map((option) => {
        const selected = option.value === value;
        return (
          <button
            aria-checked={selected}
            className={cn(
              "flex-1 rounded-sm px-3 font-medium transition-[background-color,color,box-shadow] duration-150 disabled:cursor-not-allowed disabled:opacity-40",
              size === "sm" ? "h-7 text-xs" : "h-8 text-sm",
              !selected && "text-mist hover:text-pearl",
              selected && option.tone === "buy" && "bg-buy text-[#04160f] shadow-[inset_0_1px_0_rgb(255_255_255/0.35)]",
              selected && option.tone === "sell" && "bg-sell text-[#22050a] shadow-[inset_0_1px_0_rgb(255_255_255/0.35)]",
              selected &&
                (!option.tone || option.tone === "neutral") &&
                "bg-white/[0.09] text-pearl shadow-[inset_0_1px_0_rgb(255_255_255/0.12),0_1px_2px_rgb(0_0_0/0.4)]"
            )}
            disabled={option.disabled}
            key={option.value}
            onClick={() => onChange(option.value)}
            role="radio"
            tabIndex={selected ? 0 : -1}
            type="button"
          >
            {option.label}
          </button>
        );
      })}
    </div>
  );
}
