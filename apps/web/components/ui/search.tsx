import { cn } from "@/lib/utils/cn";
import { Search as SearchIcon } from "lucide-react";
import type { InputHTMLAttributes } from "react";
import { inputClass } from "./input";

export function Search({ className, "aria-label": ariaLabel = "Search", ...props }: InputHTMLAttributes<HTMLInputElement>) {
  return (
    <label className={cn("relative block", className)}>
      <span className="sr-only">{ariaLabel}</span>
      <SearchIcon aria-hidden className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-mist" />
      <input className={cn(inputClass, "pl-9")} type="search" {...props} />
    </label>
  );
}
