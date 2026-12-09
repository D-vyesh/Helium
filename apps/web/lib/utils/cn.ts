import { clsx, type ClassValue } from "clsx";
import { extendTailwindMerge } from "tailwind-merge";

// Teach tailwind-merge about the custom type scale and radius names so that
// `text-micro` is treated as a font size (not a colour) and `rounded-shell`
// as a radius when classes are merged.
const twMerge = extendTailwindMerge({
  extend: {
    classGroups: {
      "font-size": [{ text: ["micro", "body-sm", "title-lg", "display-md", "display-lg", "display-xl"] }],
      rounded: [{ rounded: ["shell"] }],
      shadow: [{ shadow: ["panel", "lift", "pearl"] }]
    }
  }
});

export function cn(...values: ClassValue[]) {
  return twMerge(clsx(values));
}
