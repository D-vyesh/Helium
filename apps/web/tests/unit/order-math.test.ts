import { describe, expect, it } from "vitest";
import { buildOrderBody, maxQuantity, orderShape, parseDecimal, protectionPrice, toFixedDown, toFixedUp, validateTicket, type TicketInput } from "@/features/trading/order-math";

const market = { priceScale: 2, quantityScale: 5, minOrderQuantity: 0.00001, minNotional: 5, quoteAsset: "USDT", baseAsset: "BTC", enabled: true };
const ticket = (overrides: Partial<TicketInput> = {}): TicketInput => ({
  kind: "limit",
  side: "BUY",
  price: "100000",
  stopPrice: "",
  quantity: "0.01",
  timeInForce: "GTC",
  postOnly: false,
  slippagePercent: 1,
  ...overrides
});

describe("number helpers", () => {
  it("parses plain decimals only", () => {
    expect(parseDecimal(" 1.5 ")).toBe(1.5);
    expect(parseDecimal("1e3")).toBeNull();
    expect(parseDecimal("-1")).toBeNull();
    expect(parseDecimal("1,000")).toBeNull();
    expect(parseDecimal("")).toBeNull();
  });

  it("rounds down for quantities and up for price caps", () => {
    expect(toFixedDown(1.23999, 2)).toBe("1.23");
    expect(toFixedDown(1.1, 2)).toBe("1.1");
    expect(toFixedDown(0.004, 2)).toBe("");
    expect(toFixedUp(1.231, 2)).toBe("1.24");
    expect(toFixedUp(1.23, 2)).toBe("1.23");
  });

  it("sets the market-buy protection price above the best ask", () => {
    expect(protectionPrice(100000, 1, 2)).toBe("101000");
    expect(protectionPrice(1.2345, 0.5, 4)).toBe("1.2407");
    expect(protectionPrice(null, 1, 2)).toBe("");
  });
});

describe("maxQuantity", () => {
  it("leaves room for the fee on buys", () => {
    expect(maxQuantity({ side: "BUY", available: 1001, price: 100, feeRate: 0.001, quantityScale: 5 })).toBe(10);
  });

  it("uses the whole balance on sells", () => {
    expect(maxQuantity({ side: "SELL", available: 0.123456789, price: null, feeRate: 0.001, quantityScale: 5 })).toBe(0.12345);
  });

  it("is zero without a price or balance", () => {
    expect(maxQuantity({ side: "BUY", available: 100, price: null, feeRate: 0, quantityScale: 5 })).toBe(0);
    expect(maxQuantity({ side: "SELL", available: 0, price: 1, feeRate: 0, quantityScale: 5 })).toBe(0);
  });
});

describe("orderShape", () => {
  it("always sends market orders as IOC", () => {
    expect(orderShape({ kind: "market", postOnly: false, timeInForce: "GTC" })).toEqual({ type: "MARKET", timeInForce: "IOC" });
  });

  it("never sends a post-only order as IOC or FOK", () => {
    expect(orderShape({ kind: "limit", postOnly: true, timeInForce: "FOK" })).toEqual({ type: "POST_ONLY", timeInForce: "GTC" });
    expect(orderShape({ kind: "limit", postOnly: true, timeInForce: "DAY" })).toEqual({ type: "POST_ONLY", timeInForce: "DAY" });
  });

  it("maps stop tickets to STOP_LIMIT", () => {
    expect(orderShape({ kind: "stop", postOnly: false, timeInForce: "GTC" }).type).toBe("STOP_LIMIT");
  });
});

describe("validateTicket", () => {
  it("accepts a valid limit order", () => {
    expect(validateTicket(ticket(), market, { available: 10_000, reserve: 1001 })).toEqual({});
  });

  it("checks decimals, minimum size and minimum value", () => {
    expect(validateTicket(ticket({ quantity: "0.000001" }), market, {}).quantity).toMatch(/5 decimal places/);
    expect(validateTicket(ticket({ price: "1.001" }), market, {}).price).toMatch(/2 decimal places/);
    expect(validateTicket(ticket({ price: "100", quantity: "0.01" }), market, {}).quantity).toMatch(/at least 5 USDT/);
  });

  it("requires a trigger price that differs from the limit price", () => {
    expect(validateTicket(ticket({ kind: "stop" }), market, {}).stopPrice).toBe("Enter a trigger price.");
    expect(validateTicket(ticket({ kind: "stop", stopPrice: "100000" }), market, {}).stopPrice).toMatch(/must differ/);
  });

  it("needs someone on the other side for market orders", () => {
    expect(validateTicket(ticket({ kind: "market" }), market, { bestAsk: null }).form).toMatch(/no sell orders/);
    expect(validateTicket(ticket({ kind: "market", side: "SELL" }), market, { bestBid: null }).form).toMatch(/no buy orders/);
  });

  it("flags orders the balance can't cover", () => {
    expect(validateTicket(ticket(), market, { available: 500, reserve: 1001 }).form).toBe("Not enough USDT available for this order.");
  });

  it("blocks paused markets", () => {
    expect(validateTicket(ticket(), { ...market, enabled: false }, {}).form).toMatch(/paused/);
  });
});

describe("buildOrderBody", () => {
  it("sends a protection price with market buys", () => {
    expect(buildOrderBody(ticket({ kind: "market" }), "BTCUSDT", market, 100000, "id-1")).toEqual({
      clientOrderId: "id-1",
      market: "BTCUSDT",
      side: "BUY",
      type: "MARKET",
      timeInForce: "IOC",
      quantity: "0.01",
      price: "101000"
    });
  });

  it("sends no price with market sells", () => {
    expect(buildOrderBody(ticket({ kind: "market", side: "SELL" }), "BTCUSDT", market, 100000, "id-2").price).toBeUndefined();
  });

  it("sends the trigger price with stop orders", () => {
    const body = buildOrderBody(ticket({ kind: "stop", stopPrice: " 99000 " }), "BTCUSDT", market, null, "id-3");
    expect(body).toMatchObject({ type: "STOP_LIMIT", price: "100000", stopPrice: "99000" });
  });
});
