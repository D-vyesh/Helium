import { cn } from "@/lib/utils/cn";

/** Neutral monogram for an asset. We don't ship third-party coin logos. */
export function AssetMark({ asset, className }: Readonly<{ asset: string; className?: string }>) {
  return (
    <span
      aria-hidden
      className={cn(
        "grid h-8 w-8 shrink-0 place-items-center rounded-full border border-white/10 bg-gradient-to-b from-white/[0.10] to-white/[0.02] text-[0.6875rem] font-semibold tracking-tight text-pearl",
        className
      )}
    >
      {asset.slice(0, 3)}
    </span>
  );
}
