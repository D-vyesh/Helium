import type { PortfolioAsset } from "@/lib/api/types";
import { chartColors } from "@/lib/theme/chart-colors";

export type Slice = { asset: string; percent: number; value: number | null; color: string };

/**
 * Allocation bar segments. The largest assets (one per categorical colour)
 * keep their own segment; the rest fold into "Other".
 *
 * Colour follows the asset, assigned alphabetically, not by rank, so a price
 * move that reorders the segments never repaints them.
 */
export function allocationSlices(assets: readonly PortfolioAsset[]): Slice[] {
  const priced = assets.filter((asset) => asset.allocationPercent > 0);
  const byName = [...priced].sort((left, right) => left.asset.localeCompare(right.asset));
  const byValue = [...priced].sort((left, right) => right.allocationPercent - left.allocationPercent);
  const keep = new Set(byValue.slice(0, chartColors.categorical.length).map((asset) => asset.asset));
  const colorOf = new Map(byName.filter((asset) => keep.has(asset.asset)).map((asset, index) => [asset.asset, chartColors.categorical[index]]));
  const slices: Slice[] = byValue
    .filter((asset) => keep.has(asset.asset))
    .map((asset) => ({ asset: asset.asset, percent: asset.allocationPercent, value: asset.marketValue, color: colorOf.get(asset.asset) ?? chartColors.other }));
  const rest = byValue.filter((asset) => !keep.has(asset.asset));
  if (rest.length) {
    slices.push({
      asset: "Other",
      percent: rest.reduce((sum, asset) => sum + asset.allocationPercent, 0),
      value: rest.reduce((sum, asset) => sum + (asset.marketValue ?? 0), 0),
      color: chartColors.other
    });
  }
  return slices;
}
