import { cn } from "@/lib/utils/cn";
import type { CSSProperties } from "react";
import { HELIUM_LINES, spectrumPosition } from "./helium-mark";

const TICKS = [400, 450, 500, 550, 600, 650, 700] as const;

/**
 * Helium's visible emission spectrum drawn to scale (400–720 nm).
 * Brand use only: the auth layout and the homepage hero.
 * With `animate`, lines draw in once on load (skipped under reduced motion).
 */
export function EmissionSpectrum({
  className,
  animate = false,
  showScale = true,
  showLabels = true
}: Readonly<{ className?: string; animate?: boolean; showScale?: boolean; showLabels?: boolean }>) {
  return (
    <figure aria-label="Helium's visible emission lines, from 447 to 706 nanometres" className={cn("relative flex flex-col", className)} role="img">
      <div className="relative min-h-40 flex-1">
        {HELIUM_LINES.map((line, index) => {
          const left = `${spectrumPosition(line.nm) * 100}%`;
          const primary = "primary" in line;
          const style = {
            left,
            height: `${line.height * 100}%`,
            "--line": line.color,
            animationDelay: animate ? `${180 + index * 90}ms` : undefined
          } as CSSProperties;
          return (
            <span
              aria-hidden
              className={cn(
                "absolute bottom-0 -translate-x-1/2 origin-bottom rounded-full",
                primary ? "w-[3px]" : "w-[2px]",
                animate && "motion-safe:animate-line-in"
              )}
              key={line.nm}
              style={{
                ...style,
                background: "linear-gradient(to top, color-mix(in srgb, var(--line) 0%, transparent), var(--line) 38%, var(--line) 70%, color-mix(in srgb, var(--line) 15%, transparent))",
                boxShadow: primary ? "0 0 18px 2px color-mix(in srgb, var(--line) 55%, transparent)" : "0 0 10px 0 color-mix(in srgb, var(--line) 40%, transparent)"
              }}
            />
          );
        })}
        {showLabels ? (
          <span
            className="num absolute -translate-x-1/2 -translate-y-full whitespace-nowrap pb-2 text-micro font-medium text-he-587"
            style={{ left: `${spectrumPosition(587.6) * 100}%`, top: 0 }}
          >
            587.6 nm
          </span>
        ) : null}
      </div>
      {showScale ? (
        <div aria-hidden className="relative mt-3 h-5 shrink-0 border-t border-white/10">
          {TICKS.map((nm) => (
            <span className="num absolute top-1.5 -translate-x-1/2 text-[0.6875rem] text-mist/60" key={nm} style={{ left: `${spectrumPosition(nm) * 100}%` }}>
              {nm}
            </span>
          ))}
        </div>
      ) : null}
    </figure>
  );
}
