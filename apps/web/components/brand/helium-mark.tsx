import { cn } from "@/lib/utils/cn";

/**
 * Helium's emission lines (nm) mapped onto the visible band (400–720 nm).
 * The 587.6 nm "D3" line — the line helium was discovered by in sunlight —
 * is drawn tallest and widest.
 */
export const HELIUM_LINES = [
  { nm: 447.1, color: "#5A4BFF", height: 0.62 },
  { nm: 471.3, color: "#3D8BFF", height: 0.74 },
  { nm: 492.2, color: "#36D6E7", height: 0.5 },
  { nm: 501.6, color: "#5BF0A1", height: 0.62 },
  { nm: 587.6, color: "#F7C948", height: 1, primary: true },
  { nm: 667.8, color: "#FF5B5B", height: 0.74 },
  { nm: 706.5, color: "#A3123A", height: 0.5 }
] as const;

export function spectrumPosition(nm: number) {
  return (nm - 400) / 320;
}

export function HeliumMark({ className, title = "Helium" }: Readonly<{ className?: string; title?: string }>) {
  return (
    <svg aria-label={title} className={cn("h-8 w-8", className)} role="img" viewBox="0 0 64 64">
      <defs>
        <linearGradient id="helium-mark-bg" x1="0" x2="0" y1="0" y2="64" gradientUnits="userSpaceOnUse">
          <stop offset="0" stopColor="#16203a" />
          <stop offset="1" stopColor="#070b14" />
        </linearGradient>
      </defs>
      <rect fill="url(#helium-mark-bg)" height="64" rx="16" width="64" />
      <rect fill="none" height="62.5" rx="15.25" stroke="#fff" strokeOpacity="0.14" strokeWidth="1.5" width="62.5" x="0.75" y="0.75" />
      <g strokeLinecap="round">
        {HELIUM_LINES.map((line) => {
          const x = 8 + spectrumPosition(line.nm) * 48;
          const half = 20 * line.height;
          return (
            <line
              key={line.nm}
              stroke={line.color}
              strokeWidth={"primary" in line ? 4 : 3}
              x1={x}
              x2={x}
              y1={32 - half}
              y2={32 + half}
            />
          );
        })}
      </g>
    </svg>
  );
}

export function HeliumWordmark({ className }: Readonly<{ className?: string }>) {
  return (
    <span className={cn("inline-flex items-center gap-2.5", className)}>
      <HeliumMark className="h-8 w-8 shrink-0" />
      <span className="text-[1.05rem] font-semibold tracking-[-0.01em] text-pearl">Helium</span>
    </span>
  );
}
