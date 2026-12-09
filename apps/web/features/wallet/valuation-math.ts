import type { Balance } from "@/lib/api/types";

export const QUOTE_ASSET = "USDT";

export type ValuedBalance = {
  asset: string;
  available: number;
  locked: number;
  total: number;
  /** Price in USDT, or null when the asset has no USDT market. */
  price: number | null;
  value: number | null;
  /** The market to trade this asset on, if there is one. */
  market: string | null;
};

/**
 * Prices each balance from its USDT market. USDT counts at 1; an asset with
 * no USDT market (or no price yet) gets a null value rather than a guess.
 * Sorted by value, largest first, then by name.
 */
export function valueBalances(
  balances: readonly Pick<Balance, "asset" | "available" | "locked">[],
  marketByAsset: ReadonlyMap<string, string>,
  priceOf: (symbol: string) => number | null
): ValuedBalance[] {
  return balances
    .map((balance) => {
      const market = marketByAsset.get(balance.asset) ?? null;
      const price = balance.asset === QUOTE_ASSET ? 1 : market ? priceOf(market) : null;
      const total = balance.available + balance.locked;
      return { asset: balance.asset, available: balance.available, locked: balance.locked, total, price, value: price === null ? null : total * price, market };
    })
    .sort((left, right) => (right.value ?? -1) - (left.value ?? -1) || left.asset.localeCompare(right.asset));
}

/** Sums the priced rows; `unpriced` counts held assets that couldn't be valued. */
export function walletTotals(rows: readonly ValuedBalance[]) {
  let total = 0;
  let available = 0;
  let locked = 0;
  let unpriced = 0;
  for (const row of rows) {
    if (row.price === null) {
      if (row.total > 0) unpriced += 1;
      continue;
    }
    total += row.total * row.price;
    available += row.available * row.price;
    locked += row.locked * row.price;
  }
  return { total, available, locked, unpriced };
}
