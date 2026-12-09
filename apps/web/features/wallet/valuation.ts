"use client";

import { useMarkets, useTickers } from "@/features/market-data/hooks";
import { QUOTE_ASSET, valueBalances, walletTotals } from "@/features/wallet/valuation-math";
import { heliumApi } from "@/lib/api/client";
import { queryKeys } from "@/lib/query/keys";
import { useQuery } from "@tanstack/react-query";
import { useMemo } from "react";

export { QUOTE_ASSET };
export type { ValuedBalance } from "@/features/wallet/valuation-math";

/**
 * Wallet balances with an estimated USDT value, priced from each asset's
 * USDT market. USDT itself counts at 1. Assets without a USDT market show
 * no value rather than a guess.
 */
export function useWalletValuation() {
  const balances = useQuery({ queryKey: queryKeys.balances, queryFn: heliumApi.balances });
  const markets = useMarkets();

  const marketByAsset = useMemo(() => {
    const map = new Map<string, string>();
    for (const market of markets.data ?? []) {
      if (market.quoteAsset === QUOTE_ASSET) map.set(market.baseAsset, market.symbol);
    }
    return map;
  }, [markets.data]);

  const symbols = useMemo(
    () => (balances.data ?? []).map((balance) => marketByAsset.get(balance.asset)).filter((symbol): symbol is string => Boolean(symbol)),
    [balances.data, marketByAsset]
  );
  const tickers = useTickers(symbols, 15_000);

  const rows = useMemo(
    () => valueBalances(balances.data ?? [], marketByAsset, (symbol) => tickers.bySymbol.get(symbol)?.lastPrice ?? null),
    [balances.data, marketByAsset, tickers.bySymbol]
  );
  const totals = useMemo(() => walletTotals(rows), [rows]);

  return {
    rows,
    totals,
    isLoading: balances.isLoading,
    pricesLoading: markets.isLoading || tickers.isLoading,
    error: balances.error,
    isError: balances.isError,
    refetch: balances.refetch
  };
}
