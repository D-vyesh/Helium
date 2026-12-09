import { ScrollRegion } from "@/components/ui/scroll-region";
import { cn } from "@/lib/utils/cn";
import type { ReactNode } from "react";

export type Column = string | { label: ReactNode; align?: "left" | "right" | "center"; className?: string; key?: string };

function normalize(column: Column, index: number) {
  return typeof column === "string" ? { label: column, align: "left" as const, key: column } : { align: "left" as const, key: String(index), ...column };
}

/**
 * Dense data table. Scrolls horizontally inside its own container on narrow
 * screens instead of clipping, keeps a sticky header, and uses tabular
 * figures. Set `align: "right"` on numeric columns.
 */
export function DataTable({
  columns,
  rows,
  className,
  framed = true,
  dense = false,
  minWidth = 640,
  caption,
  rowKey,
  onRowClick
}: Readonly<{
  columns: Column[];
  rows: ReactNode[][];
  className?: string;
  /** Draw the panel frame. Set false when the table already sits in a Card. */
  framed?: boolean;
  dense?: boolean;
  minWidth?: number;
  caption?: string;
  rowKey?: (index: number) => string;
  onRowClick?: (index: number) => void;
}>) {
  const cols = columns.map(normalize);
  return (
    <ScrollRegion className={cn(framed && "panel rounded-lg", "relative overflow-x-auto", className)} label={caption ?? "Table"}>
      <table className="num w-full border-collapse text-left text-sm" style={{ minWidth }}>
        {caption ? <caption className="sr-only">{caption}</caption> : null}
        <thead className="sticky top-0 z-[1]">
          <tr className="border-b border-border/80">
            {cols.map((column) => (
              <th
                className={cn(
                  "whitespace-nowrap bg-[hsl(var(--card))] px-4 text-xs font-medium text-mist",
                  dense ? "py-2" : "py-2.5",
                  column.align === "right" && "text-right",
                  column.align === "center" && "text-center",
                  column.className
                )}
                key={column.key}
                scope="col"
              >
                {column.label}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((row, index) => (
            <tr
              className={cn(
                "border-b border-border/50 transition-colors last:border-b-0 hover:bg-white/[0.025]",
                onRowClick && "cursor-pointer"
              )}
              key={rowKey ? rowKey(index) : index}
              onClick={onRowClick ? () => onRowClick(index) : undefined}
            >
              {row.map((cell, cellIndex) => {
                const column = cols[cellIndex];
                return (
                  <td
                    className={cn(
                      "whitespace-nowrap px-4 text-pearl/90",
                      dense ? "py-2" : "py-3",
                      column?.align === "right" && "text-right",
                      column?.align === "center" && "text-center",
                      column?.className
                    )}
                    key={cellIndex}
                  >
                    {cell}
                  </td>
                );
              })}
            </tr>
          ))}
        </tbody>
      </table>
    </ScrollRegion>
  );
}
