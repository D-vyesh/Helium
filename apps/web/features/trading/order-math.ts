import type { MarketView, OrderSide, OrderType, PlaceOrderBody, TimeInForce } from "@/lib/api/types";

export type TicketKind = "limit" | "market" | "stop";

export type TicketInput = {
  kind: TicketKind;
  side: OrderSide;
  price: string;
  stopPrice: string;
  quantity: string;
  timeInForce: TimeInForce;
  postOnly: boolean;
  /** Market buys: how far above the best ask we're willing to pay, in percent. */
  slippagePercent: number;
};

export type TicketErrors = Partial<Record<"price" | "stopPrice" | "quantity" | "form", string>>;

const DECIMAL = /^\d+(\.\d+)?$/;

export function parseDecimal(value: string): number | null {
  const trimmed = value.trim();
  if (!DECIMAL.test(trimmed)) return null;
  const parsed = Number(trimmed);
  return Number.isFinite(parsed) ? parsed : null;
}

export function decimalPlaces(value: string): number {
  const dot = value.indexOf(".");
  return dot === -1 ? 0 : value.length - dot - 1;
}

/** Rounds towards zero to `scale` places and drops trailing zeros: 1.23999, 2 → "1.23". */
export function toFixedDown(value: number, scale: number): string {
  if (!Number.isFinite(value) || value <= 0) return "";
  const factor = 10 ** scale;
  const truncated = Math.floor(value * factor + 1e-9) / factor;
  if (truncated <= 0) return "";
  return truncated.toFixed(scale).replace(/\.?0+$/, "");
}

/** Rounds up to `scale` places (used for protection prices, so the cap is never below the target). */
export function toFixedUp(value: number, scale: number): string {
  if (!Number.isFinite(value) || value <= 0) return "";
  const factor = 10 ** scale;
  return (Math.ceil(value * factor - 1e-9) / factor).toFixed(scale).replace(/\.?0+$/, "");
}

/** The highest price a market buy may fill at: best ask plus the chosen slippage. */
export function protectionPrice(bestAsk: number | null | undefined, slippagePercent: number, priceScale: number): string {
  if (!bestAsk || bestAsk <= 0) return "";
  return toFixedUp(bestAsk * (1 + slippagePercent / 100), priceScale);
}

/** Largest quantity the available balance covers, fees included for buys. */
export function maxQuantity({
  side,
  available,
  price,
  feeRate,
  quantityScale
}: {
  side: OrderSide;
  available: number;
  price: number | null;
  feeRate: number;
  quantityScale: number;
}): number {
  if (available <= 0) return 0;
  if (side === "SELL") return Number(toFixedDown(available, quantityScale) || 0);
  if (!price || price <= 0) return 0;
  return Number(toFixedDown(available / (price * (1 + Math.max(feeRate, 0))), quantityScale) || 0);
}

/** The API order type and time in force for a ticket. */
export function orderShape(input: Pick<TicketInput, "kind" | "postOnly" | "timeInForce">): { type: OrderType; timeInForce: TimeInForce } {
  if (input.kind === "market") return { type: "MARKET", timeInForce: "IOC" };
  if (input.kind === "stop") return { type: "STOP_LIMIT", timeInForce: input.timeInForce };
  if (input.postOnly) {
    return { type: "POST_ONLY", timeInForce: input.timeInForce === "IOC" || input.timeInForce === "FOK" ? "GTC" : input.timeInForce };
  }
  return { type: "LIMIT", timeInForce: input.timeInForce };
}

/** The price that sets the order's value: limit price, or best ask/bid for market orders. */
export function referencePrice(input: Pick<TicketInput, "kind" | "side" | "price">, bestBid?: number | null, bestAsk?: number | null): number | null {
  if (input.kind === "market") return (input.side === "BUY" ? bestAsk : bestBid) ?? null;
  return parseDecimal(input.price);
}

export function validateTicket(
  input: TicketInput,
  market: Pick<MarketView, "priceScale" | "quantityScale" | "minOrderQuantity" | "minNotional" | "quoteAsset" | "baseAsset" | "enabled">,
  context: { bestBid?: number | null; bestAsk?: number | null; available?: number | null; reserve?: number | null }
): TicketErrors {
  const errors: TicketErrors = {};
  if (!market.enabled) errors.form = "Trading is paused on this market.";

  const quantity = parseDecimal(input.quantity);
  if (!input.quantity.trim()) errors.quantity = "Enter an amount.";
  else if (quantity === null || quantity <= 0) errors.quantity = "Enter a positive number.";
  else if (decimalPlaces(input.quantity.trim()) > market.quantityScale) errors.quantity = `Use up to ${market.quantityScale} decimal places.`;
  else if (quantity < market.minOrderQuantity) errors.quantity = `The minimum is ${market.minOrderQuantity} ${market.baseAsset}.`;

  if (input.kind !== "market") {
    const price = parseDecimal(input.price);
    if (!input.price.trim()) errors.price = "Enter a price.";
    else if (price === null || price <= 0) errors.price = "Enter a positive number.";
    else if (decimalPlaces(input.price.trim()) > market.priceScale) errors.price = `Use up to ${market.priceScale} decimal places.`;
  }

  if (input.kind === "stop") {
    const stop = parseDecimal(input.stopPrice);
    if (!input.stopPrice.trim()) errors.stopPrice = "Enter a trigger price.";
    else if (stop === null || stop <= 0) errors.stopPrice = "Enter a positive number.";
    else if (decimalPlaces(input.stopPrice.trim()) > market.priceScale) errors.stopPrice = `Use up to ${market.priceScale} decimal places.`;
    else if (input.stopPrice.trim() === input.price.trim()) errors.stopPrice = "The trigger price must differ from the limit price.";
  }

  if (input.kind === "market" && input.side === "BUY" && !context.bestAsk) {
    errors.form = "There are no sell orders to buy from right now.";
  }
  if (input.kind === "market" && input.side === "SELL" && !context.bestBid) {
    errors.form = "There are no buy orders to sell to right now.";
  }

  const reference = referencePrice(input, context.bestBid, context.bestAsk);
  if (!errors.quantity && !errors.price && quantity && reference && quantity * reference < market.minNotional) {
    errors.quantity = `Order value must be at least ${market.minNotional} ${market.quoteAsset}.`;
  }

  if (!errors.form && !errors.quantity && context.available !== null && context.available !== undefined && context.reserve !== null && context.reserve !== undefined) {
    if (context.reserve > context.available + 1e-12) {
      errors.form = `Not enough ${input.side === "BUY" ? market.quoteAsset : market.baseAsset} available for this order.`;
    }
  }
  return errors;
}

export function buildOrderBody(
  input: TicketInput,
  symbol: string,
  market: Pick<MarketView, "priceScale">,
  bestAsk: number | null | undefined,
  clientOrderId: string
): PlaceOrderBody {
  const { type, timeInForce } = orderShape(input);
  const body: PlaceOrderBody = { clientOrderId, market: symbol, side: input.side, type, timeInForce, quantity: input.quantity.trim() };
  if (input.kind === "market") {
    if (input.side === "BUY") body.price = protectionPrice(bestAsk, input.slippagePercent, market.priceScale);
  } else {
    body.price = input.price.trim();
  }
  if (input.kind === "stop") body.stopPrice = input.stopPrice.trim();
  return body;
}
