/**
 * Helium mock API, for local screenshots and browser tests.
 *
 * Serves the REST endpoints and WebSocket streams the web app calls, with
 * synthetic data: prices are a seeded random walk, every login is the same
 * sample account, and nothing trades on a real exchange or touches a blockchain.
 *
 * It lists the same markets as the real backend (BTC, ETH and SOL against
 * USDT). At start it reads each market's current price from Binance, or from
 * Binance.US where Binance is blocked, and the random walk ends at that price.
 * If neither answers, it uses the prices built into MARKET_DEFS.
 *
 *   node testing/e2e/mock-api.mjs                 # http://localhost:8090
 *   MOCK_API_PORT=9000 node testing/e2e/mock-api.mjs
 *   MOCK_LIVE_PRICES=0 node testing/e2e/mock-api.mjs   # offline: built-in prices
 *
 * Behaviour worth knowing when writing tests:
 * - Only 1-minute candles are served; other intervals return 503, like the
 *   real backend today, so the chart builds them from 1-minute candles.
 * - Log in with any email. A password containing "wrong" is rejected, an
 *   email starting with "mfa" asks for a code (any code but 000000 passes),
 *   and an email containing "admin" gets the ADMIN role.
 * - Orders follow the backend's rules (MARKET needs IOC, a MARKET BUY needs a
 *   protection price, POST_ONLY can't be IOC/FOK, STOP_LIMIT needs a stop
 *   price different from the limit). Resting orders fill when the walk
 *   crosses them.
 */
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { createServer } from "node:http";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";

/** Seeded pending withdrawal, so /wallet/withdraw/confirm can be opened directly. */
export const PENDING_WITHDRAWAL_ID = "7b0e3c52-4a1d-4c8e-9f21-6d5a1b2c3d4e";

const PREFIX = "/api/v1";
const HISTORY_MINUTES = 1500;
const DAY_MINUTES = 1440;
const FEE_RATE = 0.001;
const QUOTE = "USDT";
const OPEN_STATUSES = new Set(["OPEN", "PARTIALLY_FILLED", "STOP_PENDING"]);

/* ---- deterministic randomness ------------------------------------------ */

function mulberry32(seed) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const random = mulberry32(0x4e11);

function gaussian() {
  let u = 0;
  while (u === 0) u = random();
  return Math.sqrt(-2 * Math.log(u)) * Math.cos(2 * Math.PI * random());
}

function hashString(value) {
  let hash = 2166136261;
  for (const char of value) hash = Math.imul(hash ^ char.charCodeAt(0), 16777619);
  return hash >>> 0;
}

const round = (value, scale) => Number(value.toFixed(Math.max(0, Math.min(scale, 12))));
const iso = (ms) => new Date(ms).toISOString();
/** Smallest step at a scale: unit(2) = 0.01. */
const unit = (scale) => Number((10 ** -scale).toFixed(scale));
const HOUR = 3_600_000;
const DAY = 24 * HOUR;

/* ---- markets ------------------------------------------------------------ */

/**
 * The real backend's markets (HELIUM_MARKET_DATA_SYMBOLS and migration V19).
 * `price` is only a fallback for when Binance can't be reached; it was the
 * live price on 2026-12-09.
 */
const MARKET_DEFS = [
  { symbol: "BTCUSDT", baseAsset: "BTC", price: 48_320, priceScale: 2, quantityScale: 5, minuteVolume: 6, sigma: 0.0011, drift: 0.000014 },
  { symbol: "ETHUSDT", baseAsset: "ETH", price: 1_440, priceScale: 2, quantityScale: 4, minuteVolume: 85, sigma: 0.0014, drift: 0.000021 },
  { symbol: "SOLUSDT", baseAsset: "SOL", price: 60.35, priceScale: 2, quantityScale: 2, minuteVolume: 950, sigma: 0.0019, drift: -0.000024 }
];

const PRICE_SOURCES = [
  ["Binance", "https://api.binance.com"],
  ["Binance.US", "https://api.binance.us"]
];

/**
 * Current prices for `symbols`, from the first source that answers in time.
 * Returns an empty map when live prices are turned off or nothing answers.
 */
async function fetchStartPrices(symbols) {
  if (process.env.MOCK_LIVE_PRICES === "0") return { source: "built-in (MOCK_LIVE_PRICES=0)", prices: new Map() };
  const query = encodeURIComponent(JSON.stringify(symbols));
  for (const [name, origin] of PRICE_SOURCES) {
    try {
      const response = await fetch(`${origin}/api/v3/ticker/price?symbols=${query}`, { signal: AbortSignal.timeout(3_000) });
      if (!response.ok) continue;
      const prices = new Map();
      for (const item of await response.json()) {
        const price = Number(item.price);
        if (Number.isFinite(price) && price > 0) prices.set(item.symbol, price);
      }
      if (prices.size === symbols.length) return { source: name, prices };
    } catch {
      // Unreachable or too slow: try the next source.
    }
  }
  return { source: "built-in (Binance unreachable)", prices: new Map() };
}

function buildMarket(def, now) {
  const returns = Array.from({ length: HISTORY_MINUTES }, () => def.drift + gaussian() * def.sigma);
  let level = 1;
  const closes = returns.map((value) => (level *= Math.exp(value)));
  const scale = def.price / closes[closes.length - 1];
  const firstMinute = Math.floor(now / 60_000) * 60_000 - (HISTORY_MINUTES - 1) * 60_000;
  let previous = (closes[0] / Math.exp(returns[0])) * scale;
  const bars = closes.map((raw, index) => {
    const close = raw * scale;
    const open = previous;
    previous = close;
    const wick = def.sigma * 0.6;
    const volume = def.minuteVolume * (0.35 + random() * 1.3) * (1 + (Math.abs(returns[index]) / def.sigma) * 0.35);
    return {
      t: firstMinute + index * 60_000,
      o: round(open, def.priceScale),
      h: round(Math.max(open, close) * (1 + Math.abs(gaussian()) * wick), def.priceScale),
      l: round(Math.min(open, close) * (1 - Math.abs(gaussian()) * wick), def.priceScale),
      c: round(close, def.priceScale),
      v: round(volume, def.quantityScale),
      n: 20 + Math.floor(random() * 90)
    };
  });
  const market = { def, bars, last: bars[bars.length - 1].c, trades: [], seq: 1 };
  for (let index = 60; index > 0; index -= 1) addTrade(market, now - index * 1_000);
  return market;
}

function quote(market) {
  const { priceScale } = market.def;
  const tick = unit(priceScale);
  const step = Math.max(tick, round(market.last * 0.00004, priceScale));
  const bestBid = round(market.last - step / 2, priceScale);
  let bestAsk = round(market.last + step / 2, priceScale);
  if (bestAsk <= bestBid) bestAsk = round(bestBid + tick, priceScale);
  return { step, bestBid, bestAsk };
}

function addTrade(market, at) {
  const { def } = market;
  const quantity = Math.max(unit(def.quantityScale), round((def.minuteVolume / 90) * (0.1 + random() * 2.2), def.quantityScale));
  market.seq += 1;
  market.trades.unshift({
    executionId: `mock-${def.symbol}-${market.seq}`,
    market: def.symbol,
    price: market.last,
    quantity,
    quoteQuantity: round(quantity * market.last, 4),
    buyerMaker: random() < 0.5,
    sequence: market.seq,
    tradedAt: iso(at)
  });
  market.trades.length = Math.min(market.trades.length, 80);
  return quantity;
}

function advance(market, now) {
  const minute = Math.floor(now / 60_000) * 60_000;
  let bar = market.bars[market.bars.length - 1];
  while (bar.t < minute) {
    bar = { t: bar.t + 60_000, o: market.last, h: market.last, l: market.last, c: market.last, v: 0, n: 0 };
    market.bars.push(bar);
  }
  if (market.bars.length > HISTORY_MINUTES + 120) market.bars.splice(0, market.bars.length - HISTORY_MINUTES);
  const step = market.def.drift / 60 + gaussian() * market.def.sigma * 0.13;
  market.last = round(market.last * Math.exp(step), market.def.priceScale);
  bar.c = market.last;
  bar.h = Math.max(bar.h, market.last);
  bar.l = Math.min(bar.l, market.last);
  const count = 1 + Math.floor(random() * 3);
  for (let index = 0; index < count; index += 1) {
    bar.v = round(bar.v + addTrade(market, now), market.def.quantityScale);
    bar.n += 1;
  }
}

function marketView(market) {
  const { def } = market;
  return {
    symbol: def.symbol,
    baseAsset: def.baseAsset,
    quoteAsset: QUOTE,
    priceScale: def.priceScale,
    quantityScale: def.quantityScale,
    minOrderQuantity: unit(def.quantityScale),
    minNotional: 5,
    enabled: true,
    source: "mock"
  };
}

function dayWindow(market) {
  const window = market.bars.slice(-DAY_MINUTES);
  let high = -Infinity;
  let low = Infinity;
  let volume = 0;
  let quoteVolume = 0;
  let trades = 0;
  for (const bar of window) {
    high = Math.max(high, bar.h);
    low = Math.min(low, bar.l);
    volume += bar.v;
    quoteVolume += bar.v * bar.c;
    trades += bar.n;
  }
  return { open: window[0].o, high, low, volume, quoteVolume, trades, openTime: window[0].t };
}

function ticker(market, now) {
  const day = dayWindow(market);
  const { bestBid, bestAsk } = quote(market);
  const scale = market.def.priceScale;
  return {
    market: market.def.symbol,
    lastPrice: market.last,
    openPrice24h: day.open,
    highPrice24h: day.high,
    lowPrice24h: day.low,
    volume24h: round(day.volume, market.def.quantityScale),
    quoteVolume24h: round(day.quoteVolume, 2),
    tradeCount24h: day.trades,
    bestBid,
    bestAsk,
    spread: round(bestAsk - bestBid, scale),
    enabled: true,
    updatedAt: iso(now)
  };
}

function stats(market, now) {
  const day = dayWindow(market);
  const change = market.last - day.open;
  return {
    market: market.def.symbol,
    priceChange: round(change, market.def.priceScale),
    priceChangePercent: round((change / day.open) * 100, 4),
    weightedAveragePrice: round(day.quoteVolume / day.volume, market.def.priceScale),
    lastPrice: market.last,
    highPrice24h: day.high,
    lowPrice24h: day.low,
    volume24h: round(day.volume, market.def.quantityScale),
    quoteVolume24h: round(day.quoteVolume, 2),
    tradeCount24h: day.trades,
    openTime: iso(day.openTime),
    closeTime: iso(now),
    updatedAt: iso(now)
  };
}

function orderBook(market, now) {
  const { priceScale, quantityScale, minuteVolume, symbol } = market.def;
  const { step, bestBid, bestAsk } = quote(market);
  const local = mulberry32(hashString(symbol) + market.seq * 7919);
  const base = minuteVolume / 14;
  const level = (side, index, start) => {
    const wall = local() < 0.07 ? 4 : 1;
    const quantity = Math.max(unit(quantityScale), round(base * (0.15 + local() * 1.6) * (1 + index * 0.06) * wall, quantityScale));
    const price = round(side === "bid" ? start - index * step : start + index * step, priceScale);
    return { orderId: `mock-${side}-${index}`, price, remainingQuantity: quantity, receivedSequence: market.seq * 100 + index };
  };
  return {
    marketSymbol: symbol,
    lastUpdateId: market.seq,
    bids: Array.from({ length: 30 }, (_, index) => level("bid", index, bestBid)),
    asks: Array.from({ length: 30 }, (_, index) => level("ask", index, bestAsk)),
    updatedAt: iso(now)
  };
}

function candle(market, bar, now) {
  return {
    market: market.def.symbol,
    interval: "1m",
    openTime: iso(bar.t),
    closeTime: iso(bar.t + 59_999),
    open: bar.o,
    high: bar.h,
    low: bar.l,
    close: bar.c,
    volume: bar.v,
    quoteVolume: round(bar.v * bar.c, 2),
    tradeCount: bar.n,
    closed: bar.t + 60_000 <= now
  };
}

/* ---- the sample account -------------------------------------------------- */

function createAccount(markets, now) {
  const price = (symbol) => markets.get(symbol).last;
  const user = {
    id: "00000000-0000-4000-8000-000000000001",
    email: "trader@example.com",
    displayName: "Sample Trader",
    status: "ACTIVE",
    emailVerified: true,
    mfaEnabled: false,
    roles: ["USER"],
    createdAt: iso(now - 210 * DAY)
  };
  const balances = new Map(
    [
      ["USDT", 18_450.32],
      ["BTC", 0.4215],
      ["ETH", 5.8],
      ["SOL", 120.5]
    ].map(([asset, available]) => [asset, { available, locked: 0 }])
  );

  const order = (fields) => ({
    id: randomUUID(),
    userId: user.id,
    clientOrderId: `mock-${randomBytes(6).toString("hex")}`,
    internalMarketSymbol: fields.marketSymbol,
    timeInForce: "GTC",
    filledQuantity: 0,
    averageExecutionPrice: null,
    lastExecutionAt: null,
    stopPrice: null,
    ...fields,
    remainingQuantity: round(fields.quantity - (fields.filledQuantity ?? 0), 8),
    updatedAt: fields.updatedAt ?? fields.createdAt
  });
  const market = (symbol) => markets.get(symbol).def;
  const at = (offset) => iso(now - offset);
  const filled = (symbol, side, quantity, factor, offset) => {
    const limitPrice = round(price(symbol) * factor, market(symbol).priceScale);
    return order({
      marketSymbol: symbol, side, orderType: "LIMIT", status: "FILLED", quantity, limitPrice,
      filledQuantity: quantity, averageExecutionPrice: limitPrice, lastExecutionAt: at(offset - 40_000), createdAt: at(offset)
    });
  };

  const orders = [
    order({ marketSymbol: "BTCUSDT", side: "BUY", orderType: "LIMIT", status: "OPEN", quantity: 0.015, limitPrice: round(price("BTCUSDT") * 0.965, 2), createdAt: at(3 * HOUR) }),
    order({
      marketSymbol: "ETHUSDT", side: "SELL", orderType: "LIMIT", status: "PARTIALLY_FILLED", quantity: 0.8, filledQuantity: 0.25,
      limitPrice: round(price("ETHUSDT") * 1.035, 2), averageExecutionPrice: round(price("ETHUSDT") * 1.035, 2), lastExecutionAt: at(5 * HOUR), createdAt: at(26 * HOUR)
    }),
    order({
      marketSymbol: "SOLUSDT", side: "SELL", orderType: "STOP_LIMIT", status: "STOP_PENDING", quantity: 12,
      limitPrice: round(price("SOLUSDT") * 0.93, 2), stopPrice: round(price("SOLUSDT") * 0.94, 2), createdAt: at(30 * HOUR)
    }),
    filled("BTCUSDT", "SELL", 0.02, 1.012, 20 * HOUR),
    order({ marketSymbol: "ETHUSDT", side: "BUY", orderType: "LIMIT", status: "CANCELLED", quantity: 1.5, limitPrice: round(price("ETHUSDT") * 0.95, 2), createdAt: at(2 * DAY) }),
    filled("SOLUSDT", "BUY", 120.5, 1.04, 5 * DAY),
    filled("ETHUSDT", "BUY", 6.85, 0.93, 8 * DAY),
    order({ marketSymbol: "SOLUSDT", side: "BUY", orderType: "LIMIT", timeInForce: "IOC", status: "EXPIRED", quantity: 25, limitPrice: round(price("SOLUSDT") * 0.9, 2), createdAt: at(9 * DAY) }),
    filled("BTCUSDT", "BUY", 0.4415, 0.94, 12 * DAY)
  ];

  const trades = orders
    .filter((item) => item.filledQuantity > 0)
    .map((item) => ({
      executionId: `mock-fill-${item.id.slice(0, 8)}`,
      market: item.marketSymbol,
      side: item.side,
      price: item.averageExecutionPrice,
      quantity: item.filledQuantity,
      fee: round(item.filledQuantity * item.averageExecutionPrice * FEE_RATE, 4),
      time: item.lastExecutionAt
    }));

  for (const item of orders) if (OPEN_STATUSES.has(item.status)) lock(balances, markets, item);

  return {
    user,
    balances,
    orders,
    trades,
    watchlist: ["BTCUSDT", "ETHUSDT", "SOLUSDT"].map((symbol, index) => ({ marketSymbol: symbol, pinned: index === 0, sortOrder: index, createdAt: at((index + 2) * DAY) })),
    preferences: {
      userId: user.id,
      theme: "DARK",
      timezone: "UTC",
      language: "en",
      preferredFiat: "USD",
      chartInterval: "15m",
      chartStyle: "CANDLES",
      defaultMarket: "BTCUSDT",
      sidebarLayout: "EXPANDED",
      workspaceLayout: {},
      orderDefaults: {},
      notificationPreferences: {},
      updatedAt: at(7 * DAY)
    },
    notifications: [
      ["TRADING", "ORDER_PARTIALLY_FILLED", "Order partly filled", "Your ETH/USDT sell order is 31% filled.", 5 * HOUR, false],
      ["SECURITY", "NEW_SIGN_IN", "New sign-in", "Your account was signed in from Chrome on Windows.", 9 * HOUR, false],
      ["WALLET", "DEPOSIT_POSTED", "Deposit credited", "0.05 BTC is now available in your wallet.", 2 * DAY, true],
      ["MARKET", "PRICE_ALERT", "Price alert", "SOL/USDT moved above your alert price.", 3 * DAY, true],
      ["ACCOUNT", "PREFERENCES_UPDATED", "Preferences saved", "Your chart and order defaults were updated.", 7 * DAY, true]
    ].map(([category, eventType, title, message, offset, read], index) => ({
      id: `00000000-0000-4000-9000-00000000000${index + 1}`,
      userId: user.id,
      category,
      eventType,
      title,
      message,
      payload: {},
      read,
      createdAt: at(offset),
      readAt: read ? at(offset - HOUR) : null
    })),
    alerts: [
      alert(user.id, "BTCUSDT", "PRICE_ABOVE", round(price("BTCUSDT") * 1.05, 2), true, at(4 * DAY)),
      alert(user.id, "ETHUSDT", "PRICE_BELOW", round(price("ETHUSDT") * 0.9, 2), false, at(6 * DAY))
    ],
    apiKeys: [
      {
        keyId: "hk_7f3a91c2",
        label: "Portfolio tracker",
        scopes: "read",
        ipAllowlist: null,
        expiresAt: at(-62 * DAY),
        createdAt: at(28 * DAY),
        revokedAt: null,
        secretVersion: "v1",
        rotatedFromKeyId: null
      }
    ],
    sessions: [
      { id: "session-current", deviceName: "Windows PC", browser: "Chrome", ipAddress: "203.0.113.24", userAgent: "Mozilla/5.0", createdAt: at(2 * HOUR), lastSeenAt: at(60_000), expiresAt: at(-30 * DAY), status: "ACTIVE", current: true },
      { id: "session-phone", deviceName: "iPhone", browser: "Safari", ipAddress: "198.51.100.7", userAgent: "Mozilla/5.0", createdAt: at(3 * DAY), lastSeenAt: at(20 * HOUR), expiresAt: at(-27 * DAY), status: "ACTIVE", current: false }
    ],
    addresses: [depositAddress("BTC", "BTC", at(40 * DAY))],
    deposits: [
      { id: randomUUID(), asset: "BTC", network: "BTC", txHash: fakeHash("dep-1"), outputIndex: 0, amount: 0.05, confirmations: 6, status: "POSTED", createdAt: at(2 * DAY) },
      { id: randomUUID(), asset: "USDT", network: "ETH", txHash: fakeHash("dep-2"), outputIndex: 1, amount: 5000, confirmations: 64, status: "POSTED", createdAt: at(9 * DAY) },
      { id: randomUUID(), asset: "ETH", network: "ETH", txHash: fakeHash("dep-3"), outputIndex: 0, amount: 1.2, confirmations: 3, status: "DETECTED", createdAt: at(40 * 60_000) }
    ],
    withdrawals: [
      withdrawal(user.id, "BTC", "BTC", "bc1qmockdestination0000000000000000000", 0.02, "CONFIRMED", at(6 * DAY), fakeHash("wd-1")),
      // Fixed ID so the emailed-link page (/wallet/withdraw/confirm) can be opened directly.
      { ...withdrawal(user.id, "USDT", "ETH", "0x000000000000000000000000000000000000mock", 750, "REQUESTED", at(50 * 60_000), null), id: PENDING_WITHDRAWAL_ID }
    ],
    pendingAdminWithdrawals: [
      withdrawal("00000000-0000-4000-8000-000000000002", "ETH", "ETH", "0x00000000000000000000000000000000000mock2", 2.5, "REQUESTED", at(30 * 60_000), null),
      withdrawal("00000000-0000-4000-8000-000000000003", "BTC", "BTC", "bc1qmockpending11111111111111111111111", 0.31, "REQUESTED", at(2 * HOUR), null)
    ],
    totpEnabled: false
  };
}

function alert(userId, marketSymbol, conditionType, threshold, enabled, createdAt) {
  return {
    id: randomUUID(), userId, marketSymbol, conditionType, threshold, repeating: false, enabled,
    deliveryInApp: true, deliveryEmail: false, deliveryPush: false, expiresAt: null,
    lastEvaluatedPrice: null, triggeredAt: null, createdAt, updatedAt: createdAt
  };
}

function fakeHash(seed) {
  return createHash("sha256").update(`helium-mock-${seed}`).digest("hex");
}

function withdrawal(userId, asset, network, destination, amount, status, createdAt, txHash) {
  return { id: randomUUID(), clientRequestId: randomUUID(), userId, asset, network, destination, memo: null, amount, fee: asset === "BTC" ? 0.0002 : asset === "ETH" ? 0.002 : 1, status, createdAt, txHash };
}

/** A pattern that looks like a QR code. It doesn't encode anything. */
function pseudoQr(seed) {
  const size = 25;
  const cell = 8;
  const local = mulberry32(hashString(seed));
  const finder = (x, y) => (x < 7 && y < 7) || (x >= size - 7 && y < 7) || (x < 7 && y >= size - 7);
  const finderOn = (x, y) => {
    const fx = x >= size - 7 ? x - (size - 7) : x;
    const fy = y >= size - 7 ? y - (size - 7) : y;
    return fx === 0 || fx === 6 || fy === 0 || fy === 6 || (fx >= 2 && fx <= 4 && fy >= 2 && fy <= 4);
  };
  let rects = "";
  for (let y = 0; y < size; y += 1) {
    for (let x = 0; x < size; x += 1) {
      const on = finder(x, y) ? finderOn(x, y) : local() < 0.48;
      if (on) rects += `<rect x="${x * cell + 16}" y="${y * cell + 16}" width="${cell}" height="${cell}"/>`;
    }
  }
  const dimension = size * cell + 32;
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${dimension} ${dimension}"><rect width="100%" height="100%" fill="#fff"/><g fill="#000">${rects}</g></svg>`;
  return `data:image/svg+xml;base64,${Buffer.from(svg).toString("base64")}`;
}

function depositAddress(asset, network, createdAt) {
  const address = network === "BTC" ? `bc1qmock${randomBytes(15).toString("hex")}` : `0x${randomBytes(20).toString("hex")}`;
  return {
    id: randomUUID(), asset, network, address, memo: null, status: "ACTIVE", createdAt,
    paymentUri: `${network === "BTC" ? "bitcoin" : "ethereum"}:${address}`,
    qrCodeDataUrl: pseudoQr(address)
  };
}

function balance(balances, asset) {
  if (!balances.has(asset)) balances.set(asset, { available: 0, locked: 0 });
  return balances.get(asset);
}

/** Funds an open order holds: quote plus fee for buys, base for sells. */
function reserveFor(order, def) {
  if (order.side === "BUY") return { asset: QUOTE, amount: round(order.remainingQuantity * order.limitPrice * (1 + FEE_RATE), 8) };
  return { asset: def.baseAsset, amount: order.remainingQuantity };
}

function lock(balances, markets, order) {
  const { asset, amount } = reserveFor(order, markets.get(order.marketSymbol).def);
  const entry = balance(balances, asset);
  entry.available = round(entry.available - amount, 8);
  entry.locked = round(entry.locked + amount, 8);
}

function unlock(balances, markets, order) {
  const { asset, amount } = reserveFor(order, markets.get(order.marketSymbol).def);
  const entry = balance(balances, asset);
  entry.available = round(entry.available + amount, 8);
  entry.locked = round(Math.max(0, entry.locked - amount), 8);
}

function dashboardCard(market, now) {
  const t = ticker(market, now);
  const window = market.bars.slice(-DAY_MINUTES);
  const miniChart = [];
  for (let index = 0; index < window.length; index += 30) miniChart.push(window[index].c);
  miniChart.push(market.last);
  return {
    marketSymbol: market.def.symbol,
    baseAsset: market.def.baseAsset,
    quoteAsset: QUOTE,
    currentPrice: t.lastPrice,
    priceChangePercent24h: round(((t.lastPrice - t.openPrice24h) / t.openPrice24h) * 100, 4),
    highPrice24h: t.highPrice24h,
    lowPrice24h: t.lowPrice24h,
    volume24h: t.volume24h,
    quoteVolume24h: t.quoteVolume24h,
    marketStatus: "OPEN",
    bestBid: t.bestBid,
    bestAsk: t.bestAsk,
    spread: t.spread,
    updatedAt: t.updatedAt,
    miniChart
  };
}

/* ---- HTTP plumbing -------------------------------------------------------- */

class HttpError extends Error {
  constructor(status, detail, title) {
    super(detail);
    this.status = status;
    this.title = title ?? (status === 400 ? "Bad Request" : status === 401 ? "Unauthorized" : status === 404 ? "Not Found" : "Error");
  }
}

const fail = (status, detail, title) => {
  throw new HttpError(status, detail, title);
};

async function readBody(req) {
  const chunks = [];
  for await (const chunk of req) chunks.push(chunk);
  if (!chunks.length) return {};
  try {
    return JSON.parse(Buffer.concat(chunks).toString("utf8"));
  } catch {
    return fail(400, "The request body isn't valid JSON.");
  }
}

function corsHeaders(req) {
  return {
    "access-control-allow-origin": req.headers.origin ?? "*",
    "access-control-allow-credentials": "true",
    "access-control-allow-methods": "GET,POST,PUT,PATCH,DELETE,OPTIONS",
    "access-control-allow-headers": req.headers["access-control-request-headers"] ?? "content-type,authorization,x-session-token",
    vary: "Origin"
  };
}

function send(req, res, status, body, contentType = "application/json") {
  const headers = corsHeaders(req);
  if (status === 204 || body === undefined) {
    res.writeHead(204, headers);
    res.end();
    return;
  }
  res.writeHead(status, { ...headers, "content-type": contentType });
  res.end(contentType === "application/json" ? JSON.stringify(body) : body);
}

function requireAuth(req) {
  const header = req.headers.authorization ?? "";
  if (!header.startsWith("Bearer mock-")) fail(401, "Log in to continue.");
}

function parseDecimal(value, field) {
  const number = typeof value === "number" ? value : Number.parseFloat(String(value ?? ""));
  if (!Number.isFinite(number) || number <= 0) fail(400, `${field} must be a positive number.`);
  return number;
}

function decimals(value) {
  const text = String(value);
  const dot = text.indexOf(".");
  return dot === -1 ? 0 : text.length - dot - 1;
}

/* ---- server ---------------------------------------------------------------- */

export async function startMockApi({ port = Number(process.env.MOCK_API_PORT ?? 8090), tickMs = 1000, log = true } = {}) {
  const start = await fetchStartPrices(MARKET_DEFS.map((def) => def.symbol));
  const startedAt = Date.now();
  const markets = new Map(
    MARKET_DEFS.map((def) => {
      const livePrice = start.prices.get(def.symbol);
      const startDef = livePrice ? { ...def, price: round(livePrice, def.priceScale) } : def;
      return [def.symbol, buildMarket(startDef, startedAt)];
    })
  );
  const account = createAccount(markets, startedAt);
  const sockets = new Set();

  const getMarket = (symbol) => markets.get(String(symbol).toUpperCase()) ?? fail(404, `No market called ${symbol}.`);

  const tokens = () => ({
    accessToken: `mock-access-${randomUUID()}`,
    accessTokenExpiresAt: iso(Date.now() + 15 * 60_000),
    refreshToken: `mock-refresh-${randomUUID()}`,
    refreshTokenExpiresAt: iso(Date.now() + 30 * DAY),
    roles: account.user.roles
  });
  const login = () => ({ ...tokens(), sessionToken: `mock-session-${randomUUID()}`, user: account.user });

  const notifyOrders = (order) => broadcast("/ws/trading/orders", { type: "order", time: iso(Date.now()), payload: order });

  function fill(order, price, now) {
    const def = markets.get(order.marketSymbol).def;
    const quantity = order.remainingQuantity;
    const notional = quantity * price;
    const fee = round(notional * FEE_RATE, 8);
    const quoteBalance = balance(account.balances, QUOTE);
    const baseBalance = balance(account.balances, def.baseAsset);
    if (order.side === "BUY") {
      quoteBalance.available = round(quoteBalance.available - notional - fee, 8);
      baseBalance.available = round(baseBalance.available + quantity, 8);
    } else {
      baseBalance.available = round(baseBalance.available - quantity, 8);
      quoteBalance.available = round(quoteBalance.available + notional - fee, 8);
    }
    const previousFilled = order.filledQuantity;
    order.filledQuantity = round(previousFilled + quantity, 8);
    order.averageExecutionPrice = round(((order.averageExecutionPrice ?? price) * previousFilled + price * quantity) / order.filledQuantity, def.priceScale);
    order.remainingQuantity = 0;
    order.status = "FILLED";
    order.lastExecutionAt = iso(now);
    order.updatedAt = iso(now);
    account.trades.unshift({ executionId: `mock-fill-${randomBytes(4).toString("hex")}`, market: order.marketSymbol, side: order.side, price, quantity, fee: round(fee, 4), time: iso(now) });
  }

  function placeOrder(body, { preview = false } = {}) {
    const market = getMarket(body.market);
    const def = market.def;
    const side = body.side;
    const type = body.type;
    const timeInForce = body.timeInForce ?? "GTC";
    if (side !== "BUY" && side !== "SELL") fail(400, "side must be BUY or SELL.");
    if (!["LIMIT", "MARKET", "STOP_LIMIT", "POST_ONLY"].includes(type)) fail(400, "type must be LIMIT, MARKET, STOP_LIMIT or POST_ONLY.");
    if (!["GTC", "IOC", "FOK", "DAY"].includes(timeInForce)) fail(400, "timeInForce must be GTC, IOC, FOK or DAY.");
    const quantity = parseDecimal(body.quantity, "quantity");
    if (decimals(body.quantity) > def.quantityScale) fail(400, `Quantity allows at most ${def.quantityScale} decimal places.`);
    if (quantity < unit(def.quantityScale)) fail(400, "Quantity is below the market minimum.");

    const { bestBid, bestAsk } = quote(market);
    let price;
    if (type === "MARKET") {
      if (timeInForce !== "IOC") fail(400, "Market orders must use IOC time in force.");
      if (side === "BUY") price = parseDecimal(body.price, "price (protection price for a market buy)");
      else price = bestBid;
    } else {
      price = parseDecimal(body.price, "price");
      if (decimals(body.price) > def.priceScale) fail(400, `Price allows at most ${def.priceScale} decimal places.`);
    }
    if (type === "POST_ONLY" && (timeInForce === "IOC" || timeInForce === "FOK")) fail(400, "Post-only orders can't use IOC or FOK.");
    let stopPrice = null;
    if (type === "STOP_LIMIT") {
      stopPrice = parseDecimal(body.stopPrice, "stopPrice");
      if (stopPrice === price) fail(400, "The stop price must differ from the limit price.");
    }
    const referencePrice = type === "MARKET" ? (side === "BUY" ? bestAsk : bestBid) : price;
    if (quantity * referencePrice < 5) fail(400, "The order value is below the 5 USDT minimum.");

    const reserve = side === "BUY" ? { asset: QUOTE, amount: round(quantity * price * (1 + FEE_RATE), 8) } : { asset: def.baseAsset, amount: quantity };
    const notional = round(quantity * referencePrice, 8);
    if (preview) {
      return {
        marketSymbol: def.symbol, internalMarketSymbol: def.symbol, baseAsset: def.baseAsset, quoteAsset: QUOTE,
        side, orderType: type, timeInForce, quantity, limitPrice: price, notional,
        estimatedFee: round(notional * FEE_RATE, 8), feeAsset: QUOTE, feeRate: FEE_RATE,
        reserveAsset: reserve.asset, reserveAmount: reserve.amount,
        minOrderQuantity: unit(def.quantityScale), minNotional: 5, priceScale: def.priceScale, quantityScale: def.quantityScale,
        supportedOrderTypes: ["LIMIT", "MARKET", "STOP_LIMIT", "POST_ONLY"]
      };
    }
    if (balance(account.balances, reserve.asset).available < reserve.amount) fail(400, `Not enough ${reserve.asset} available for this order.`, "Insufficient funds");

    const crosses = side === "BUY" ? price >= bestAsk : price <= bestBid;
    if (type === "POST_ONLY" && crosses) fail(400, "This post-only order would trade immediately, so it was rejected.");

    const now = Date.now();
    const order = {
      id: randomUUID(), userId: account.user.id, clientOrderId: body.clientOrderId ?? randomUUID(),
      marketSymbol: def.symbol, internalMarketSymbol: def.symbol, side, orderType: type, status: "OPEN", timeInForce,
      quantity, limitPrice: type === "MARKET" && side === "SELL" ? null : price, stopPrice,
      filledQuantity: 0, remainingQuantity: quantity, averageExecutionPrice: null, lastExecutionAt: null,
      createdAt: iso(now), updatedAt: iso(now)
    };
    account.orders.unshift(order);

    if (type === "STOP_LIMIT") {
      order.status = "STOP_PENDING";
      lock(account.balances, markets, order);
    } else if (type === "MARKET" || (type === "LIMIT" && crosses)) {
      const execution = side === "BUY" ? bestAsk : bestBid;
      if (type === "MARKET" && side === "BUY" && execution > price) order.status = "CANCELLED";
      else fill(order, execution, now);
    } else if (timeInForce === "IOC" || timeInForce === "FOK") {
      order.status = timeInForce === "FOK" ? "EXPIRED" : "CANCELLED";
    } else {
      lock(account.balances, markets, order);
    }
    notifyOrders(order);
    return { orderId: order.id };
  }

  function cancelOrder(id) {
    const order = account.orders.find((item) => item.id === id) ?? fail(404, "No order with that ID.");
    if (!OPEN_STATUSES.has(order.status)) fail(409, "This order is no longer open.", "Conflict");
    unlock(account.balances, markets, order);
    order.status = "CANCELLED";
    order.updatedAt = iso(Date.now());
    notifyOrders(order);
  }

  function matchRestingOrders(now) {
    for (const order of account.orders) {
      if (!OPEN_STATUSES.has(order.status)) continue;
      const market = markets.get(order.marketSymbol);
      if (order.status === "STOP_PENDING") {
        const triggered = order.side === "BUY" ? market.last >= order.stopPrice : market.last <= order.stopPrice;
        if (triggered) {
          order.status = "OPEN";
          order.updatedAt = iso(now);
          notifyOrders(order);
        }
        continue;
      }
      const crosses = order.side === "BUY" ? market.last <= order.limitPrice : market.last >= order.limitPrice;
      if (crosses) {
        unlock(account.balances, markets, order);
        fill(order, order.limitPrice, now);
        notifyOrders(order);
      }
    }
  }

  function portfolio(now) {
    const assets = [...account.balances.entries()]
      .filter(([, entry]) => entry.available + entry.locked > 0)
      .map(([asset, entry]) => {
        const market = markets.get(`${asset}${QUOTE}`);
        const total = round(entry.available + entry.locked, 8);
        const t = market ? ticker(market, now) : null;
        const price = asset === QUOTE ? 1 : t?.lastPrice ?? null;
        const open = asset === QUOTE ? 1 : t?.openPrice24h ?? null;
        const average = price === null ? null : asset === QUOTE ? 1 : round(price * 0.93, market.def.priceScale);
        return {
          asset, available: entry.available, locked: entry.locked, total, currentPrice: price,
          marketValue: price === null ? null : round(total * price, 2), allocationPercent: 0,
          priceChangePercent24h: asset === QUOTE ? 0 : t ? round(((t.lastPrice - t.openPrice24h) / t.openPrice24h) * 100, 4) : null,
          averageAcquisitionPrice: average, unrealizedPnl: price === null || average === null ? null : round((price - average) * total, 2),
          dailyChange: price === null || open === null ? null : round((price - open) * total, 2), priceUpdatedAt: iso(now)
        };
      });
    const totalValue = round(assets.reduce((sum, item) => sum + (item.marketValue ?? 0), 0), 2);
    const dailyChange = round(assets.reduce((sum, item) => sum + (item.dailyChange ?? 0), 0), 2);
    for (const item of assets) item.allocationPercent = totalValue ? round(((item.marketValue ?? 0) / totalValue) * 100, 2) : 0;
    assets.sort((left, right) => (right.marketValue ?? 0) - (left.marketValue ?? 0));
    return { totalValue, dailyChange, dailyChangePercent: totalValue ? round((dailyChange / (totalValue - dailyChange)) * 100, 4) : null, assetCount: assets.length, assets };
  }

  const watchlist = (now) =>
    [...account.watchlist].sort((a, b) => a.sortOrder - b.sortOrder).map((item) => ({ ...item, market: markets.has(item.marketSymbol) ? dashboardCard(markets.get(item.marketSymbol), now) : null }));

  const activity = () =>
    account.orders.slice(0, 8).map((order) => ({
      id: order.id,
      category: "TRADING",
      eventType: `ORDER_${order.status}`,
      summary: `${order.side === "BUY" ? "Buy" : "Sell"} ${order.quantity} ${markets.get(order.marketSymbol).def.baseAsset} (${order.status.toLowerCase().replace(/_/g, " ")})`,
      occurredAt: order.updatedAt
    }));

  /** [method, pattern, handler, { auth }] — handlers get (match groups, body, url, req). */
  const routes = [
    // auth
    ["POST", /^\/auth\/login$/, (_, body) => {
      const email = String(body.email ?? "").trim().toLowerCase();
      if (!email || String(body.password ?? "").includes("wrong")) fail(401, "That email and password don't match an account.");
      account.user.email = email;
      account.user.displayName = email.split("@")[0].replace(/[._-]+/g, " ").replace(/\b\w/g, (letter) => letter.toUpperCase());
      account.user.roles = email.includes("admin") ? ["USER", "ADMIN", "TREASURY_ADMIN", "AUDITOR"] : ["USER"];
      if (email.startsWith("mfa")) return { mfaSessionToken: `mock-mfa-${randomUUID()}` };
      return login();
    }, { auth: false }],
    ["POST", /^\/auth\/mfa\/totp\/(challenge|backup)$/, (_, body) => {
      if ((body.code ?? body.backupCode) === "000000") fail(401, "That code isn't valid. Check your authenticator app and try again.");
      return login();
    }, { auth: false }],
    ["POST", /^\/auth\/refresh$/, () => tokens(), { auth: false }],
    ["POST", /^\/auth\/logout$/, () => undefined, { auth: false }],
    ["POST", /^\/auth\/(signup|register)$/, (_, body) => {
      if (!body.email) fail(400, "Enter an email address.");
      return { userId: randomUUID(), emailVerificationRequired: true };
    }, { auth: false }],
    ["POST", /^\/auth\/email-verification$/, (_, body) => {
      if (body.token === "expired") fail(400, "This verification link has expired. Ask for a new one.");
      return { verified: true };
    }, { auth: false }],
    ["POST", /^\/auth\/email-verification\/resend$/, () => ({ verified: false }), { auth: false }],
    ["POST", /^\/auth\/password-reset\/request$/, () => ({ accepted: true }), { auth: false }],
    ["POST", /^\/auth\/password-reset\/confirm$/, (_, body) => {
      if (body.token === "expired") fail(400, "This reset link has expired. Ask for a new one.");
      return { success: true };
    }, { auth: false }],
    ["GET", /^\/auth\/session$/, () => ({ ...account.user, mfaEnabled: account.totpEnabled })],
    ["POST", /^\/auth\/password\/change$/, (_, body) => {
      if (String(body.currentPassword ?? "").includes("wrong")) fail(400, "Your current password is incorrect.");
      return { success: true };
    }],
    ["POST", /^\/auth\/mfa\/totp\/setup$/, () => ({
      secret: "JBSWY3DPEHPK3PXP",
      otpAuthUrl: `otpauth://totp/Helium:${encodeURIComponent(account.user.email)}?secret=JBSWY3DPEHPK3PXP&issuer=Helium`,
      qrCodeDataUrl: pseudoQr("totp")
    })],
    ["POST", /^\/auth\/mfa\/totp\/confirm$/, (_, body) => {
      if (body.code === "000000") fail(400, "That code isn't valid. Check your authenticator app and try again.");
      account.totpEnabled = true;
      return { enabled: true, backupCodes: backupCodes() };
    }],
    ["DELETE", /^\/auth\/mfa\/totp$/, () => {
      account.totpEnabled = false;
      return { disabled: true };
    }],
    ["GET", /^\/auth\/mfa\/totp\/backup-codes$/, () => ({ codes: backupCodes() })],
    ["POST", /^\/auth\/mfa\/totp\/backup-codes\/regenerate$/, () => ({ codes: backupCodes() })],
    ["GET", /^\/sessions$/, () => account.sessions.filter((item) => item.status === "ACTIVE")],
    ["DELETE", /^\/sessions\/all$/, () => {
      for (const item of account.sessions) if (!item.current) item.status = "REVOKED";
    }],
    ["DELETE", /^\/sessions\/([^/]+)$/, ([id]) => {
      const session = account.sessions.find((item) => item.id === id) ?? fail(404, "No session with that ID.");
      session.status = "REVOKED";
    }],

    // market data
    ["GET", /^\/markets$/, () => [...markets.values()].map(marketView), { auth: false }],
    ["GET", /^\/markets\/status$/, () => ({ enabled: true, connected: true, lastMessageAt: iso(Date.now()), reconnects: 0, droppedMessages: 0, snapshotRebuilds: 0, source: "mock" }), { auth: false }],
    ["GET", /^\/markets\/([^/]+)$/, ([symbol]) => marketView(getMarket(symbol)), { auth: false }],
    ["GET", /^\/markets\/([^/]+)\/ticker$/, ([symbol]) => ticker(getMarket(symbol), Date.now()), { auth: false }],
    ["GET", /^\/markets\/([^/]+)\/stats$/, ([symbol]) => stats(getMarket(symbol), Date.now()), { auth: false }],
    ["GET", /^\/markets\/([^/]+)\/orderbook$/, ([symbol]) => orderBook(getMarket(symbol), Date.now()), { auth: false }],
    ["GET", /^\/markets\/([^/]+)\/trades$/, ([symbol]) => getMarket(symbol).trades.slice(0, 50), { auth: false }],
    ["GET", /^\/markets\/([^/]+)\/candles$/, ([symbol], _, url) => {
      const market = getMarket(symbol);
      const interval = url.searchParams.get("interval") ?? "1m";
      if (interval !== "1m") fail(503, `Candles for ${interval} aren't available yet. Only 1-minute candles are served.`, "Service Unavailable");
      const limit = Math.min(HISTORY_MINUTES, Math.max(1, Number.parseInt(url.searchParams.get("limit") ?? "", 10) || HISTORY_MINUTES));
      const now = Date.now();
      return market.bars.slice(-limit).map((bar) => candle(market, bar, now));
    }, { auth: false }],

    // dashboard
    ["GET", /^\/dashboard$/, () => {
      const now = Date.now();
      const cards = [...markets.values()].map((market) => dashboardCard(market, now));
      return {
        portfolio: portfolio(now),
        watchlist: watchlist(now),
        markets: cards,
        topMovers: [...cards].sort((a, b) => Math.abs(b.priceChangePercent24h) - Math.abs(a.priceChangePercent24h)).slice(0, 4),
        activity: activity(),
        exchangeStatus: { connected: true, source: "mock", lastSynchronization: iso(now), reconnects: 0, droppedMessages: 0, activeMarkets: markets.size }
      };
    }],
    ["GET", /^\/dashboard\/portfolio$/, () => portfolio(Date.now())],
    ["GET", /^\/dashboard\/markets$/, () => [...markets.values()].map((market) => dashboardCard(market, Date.now()))],
    ["GET", /^\/dashboard\/activity$/, () => activity()],
    ["GET", /^\/dashboard\/watchlist$/, () => watchlist(Date.now())],
    ["POST", /^\/dashboard\/watchlist$/, (_, body) => {
      const symbol = String(body.marketSymbol ?? "").toUpperCase();
      getMarket(symbol);
      const existing = account.watchlist.find((item) => item.marketSymbol === symbol);
      if (existing) Object.assign(existing, { pinned: Boolean(body.pinned), sortOrder: Number(body.sortOrder ?? existing.sortOrder) });
      else account.watchlist.push({ marketSymbol: symbol, pinned: Boolean(body.pinned), sortOrder: Number(body.sortOrder ?? account.watchlist.length), createdAt: iso(Date.now()) });
      return watchlist(Date.now());
    }],
    ["DELETE", /^\/dashboard\/watchlist\/([^/]+)$/, ([symbol]) => {
      account.watchlist = account.watchlist.filter((item) => item.marketSymbol !== symbol.toUpperCase());
      return watchlist(Date.now());
    }],

    // notifications
    ["GET", /^\/notifications$/, () => account.notifications],
    ["GET", /^\/notifications\/unread-count$/, () => ({ unread: account.notifications.filter((item) => !item.read).length })],
    ["POST", /^\/notifications\/read-all$/, () => {
      for (const item of account.notifications) if (!item.read) Object.assign(item, { read: true, readAt: iso(Date.now()) });
    }],
    ["POST", /^\/notifications\/([^/]+)\/read$/, ([id]) => {
      const item = account.notifications.find((entry) => entry.id === id) ?? fail(404, "No notification with that ID.");
      Object.assign(item, { read: true, readAt: iso(Date.now()) });
    }],
    ["DELETE", /^\/notifications\/([^/]+)$/, ([id]) => {
      account.notifications = account.notifications.filter((item) => item.id !== id);
    }],

    // price alerts
    ["GET", /^\/price-alerts$/, () => account.alerts],
    ["POST", /^\/price-alerts$/, (_, body) => {
      getMarket(body.marketSymbol);
      const created = { ...alert(account.user.id, body.marketSymbol, body.conditionType, parseDecimal(body.threshold, "threshold"), body.enabled !== false, iso(Date.now())), repeating: Boolean(body.repeating), deliveryEmail: Boolean(body.deliveryEmail), deliveryPush: Boolean(body.deliveryPush) };
      account.alerts.unshift(created);
      return created;
    }],
    ["POST", /^\/price-alerts\/([^/]+)\/(enable|disable)$/, ([id, action]) => {
      const item = account.alerts.find((entry) => entry.id === id) ?? fail(404, "No alert with that ID.");
      Object.assign(item, { enabled: action === "enable", updatedAt: iso(Date.now()) });
      return item;
    }],
    ["DELETE", /^\/price-alerts\/([^/]+)$/, ([id]) => {
      account.alerts = account.alerts.filter((item) => item.id !== id);
    }],

    // preferences
    ["GET", /^\/preferences$/, () => account.preferences],
    ["PUT", /^\/preferences$/, (_, body) => {
      Object.assign(account.preferences, body, { userId: account.user.id, updatedAt: iso(Date.now()) });
      return account.preferences;
    }],

    // trading
    ["POST", /^\/orders\/preview$/, (_, body) => placeOrder(body, { preview: true })],
    ["POST", /^\/orders$/, (_, body) => placeOrder(body)],
    ["GET", /^\/orders\/open$/, () => account.orders.filter((order) => OPEN_STATUSES.has(order.status))],
    ["GET", /^\/orders\/history$/, () => account.orders],
    ["GET", /^\/orders\/([^/]+)$/, ([id]) => account.orders.find((order) => order.id === id) ?? fail(404, "No order with that ID.")],
    ["DELETE", /^\/orders\/([^/]+)$/, ([id]) => cancelOrder(id)],
    ["GET", /^\/trades\/history$/, () => account.trades],

    // wallet
    ["GET", /^\/wallet\/balances$/, () => [...account.balances.entries()].map(([asset, entry]) => ({ asset, available: entry.available, locked: entry.locked }))],
    ["GET", /^\/wallet\/addresses$/, () => account.addresses],
    ["POST", /^\/wallet\/addresses$/, (_, body) => {
      if (!body.asset || !body.network) fail(400, "Choose an asset and a network.");
      const created = depositAddress(String(body.asset).toUpperCase(), String(body.network).toUpperCase(), iso(Date.now()));
      account.addresses.unshift(created);
      return created;
    }],
    ["GET", /^\/wallet\/deposits$/, () => account.deposits],
    ["GET", /^\/wallet\/withdrawals$/, () => account.withdrawals],
    ["POST", /^\/wallet\/withdrawals$/, (_, body) => {
      const amount = parseDecimal(body.amount, "amount");
      const asset = String(body.asset ?? "").toUpperCase();
      const entry = balance(account.balances, asset);
      if (entry.available < amount) fail(400, `Not enough ${asset} available to withdraw.`, "Insufficient funds");
      if (!body.destination) fail(400, "Enter a destination address.");
      entry.available = round(entry.available - amount, 8);
      entry.locked = round(entry.locked + amount, 8);
      const created = withdrawal(account.user.id, asset, String(body.network ?? asset).toUpperCase(), body.destination, amount, "REQUESTED", iso(Date.now()), null);
      created.clientRequestId = body.clientRequestId ?? created.clientRequestId;
      account.withdrawals.unshift(created);
      return { withdrawalId: created.id, clientRequestId: created.clientRequestId, userId: created.userId, assetCode: asset, networkCode: created.network, amount, fee: created.fee, status: created.status, broadcastTxHash: null };
    }],
    ["POST", /^\/wallet\/withdrawals\/([^/]+)\/authorization\/email$/, ([id], body) => {
      if (body.token === "expired") fail(400, "This confirmation link has expired. Ask for a new one.");
      return { withdrawalId: id, emailConfirmed: true, mfaConfirmed: false, emailExpiresAt: null };
    }],
    ["POST", /^\/wallet\/withdrawals\/([^/]+)\/authorization\/email\/resend$/, ([id]) => ({ withdrawalId: id, emailConfirmed: false, mfaConfirmed: false, emailExpiresAt: iso(Date.now() + 30 * 60_000) })],
    ["POST", /^\/wallet\/withdrawals\/([^/]+)\/authorization\/mfa$/, ([id], body) => {
      if (body.totpCode === "000000") fail(400, "That code isn't valid. Check your authenticator app and try again.");
      return { withdrawalId: id, emailConfirmed: true, mfaConfirmed: true, emailExpiresAt: null };
    }],

    // API keys
    ["GET", /^\/api-keys$/, () => account.apiKeys],
    ["POST", /^\/api-keys$/, (_, body) => {
      if (!String(body.label ?? "").trim()) fail(400, "Give the key a name.");
      const keyId = `hk_${randomBytes(4).toString("hex")}`;
      const scopes = Array.isArray(body.scopes) && body.scopes.length ? body.scopes : ["read"];
      const now = Date.now();
      account.apiKeys.unshift({ keyId, label: body.label, scopes: scopes.join(","), ipAllowlist: Array.isArray(body.ipAllowlist) && body.ipAllowlist.length ? body.ipAllowlist.join(",") : null, expiresAt: iso(now + 90 * DAY), createdAt: iso(now), revokedAt: null, secretVersion: "v1", rotatedFromKeyId: null });
      return { keyId, secret: `${keyId}.${randomBytes(24).toString("hex")}`, scopes, expiresAt: iso(now + 90 * DAY) };
    }],
    ["POST", /^\/api-keys\/([^/]+)\/rotate$/, ([id]) => {
      const key = account.apiKeys.find((item) => item.keyId === id && !item.revokedAt) ?? fail(404, "No active key with that ID.");
      const now = Date.now();
      key.revokedAt = iso(now);
      const keyId = `hk_${randomBytes(4).toString("hex")}`;
      account.apiKeys.unshift({ ...key, keyId, createdAt: iso(now), revokedAt: null, expiresAt: iso(now + 90 * DAY), secretVersion: "v2", rotatedFromKeyId: id });
      return { keyId, secret: `${keyId}.${randomBytes(24).toString("hex")}`, scopes: key.scopes.split(","), expiresAt: iso(now + 90 * DAY) };
    }],
    ["DELETE", /^\/api-keys\/([^/]+)$/, ([id]) => {
      const key = account.apiKeys.find((item) => item.keyId === id) ?? fail(404, "No key with that ID.");
      key.revokedAt = iso(Date.now());
      return { revoked: true };
    }],

    // admin
    ["GET", /^\/admin\/users$/, () => [
      account.user,
      { id: "00000000-0000-4000-8000-000000000002", email: "maria@example.com", displayName: "Maria Example", status: "ACTIVE", emailVerified: true, mfaEnabled: true, roles: ["USER"], createdAt: iso(startedAt - 90 * DAY) },
      { id: "00000000-0000-4000-8000-000000000003", email: "lee@example.com", displayName: "Lee Example", status: "ACTIVE", emailVerified: true, mfaEnabled: false, roles: ["USER"], createdAt: iso(startedAt - 41 * DAY) },
      { id: "00000000-0000-4000-8000-000000000004", email: "new.user@example.com", displayName: "New User", status: "EMAIL_UNVERIFIED", emailVerified: false, mfaEnabled: false, roles: ["USER"], createdAt: iso(startedAt - 2 * HOUR) }
    ], { roles: true }],
    ["GET", /^\/admin\/audit$/, () => [
      ["WITHDRAWAL_APPROVED", "withdrawal/7d1c", "Approved 0.5 ETH to 0x…mock", 2 * HOUR],
      ["MARKET_FEE_UPDATED", "market/BTCUSDT", "Taker fee 0.10%, maker fee 0.08%", 26 * HOUR],
      ["USER_LOCKED", "user/0003", "Locked after 5 failed sign-ins", 3 * DAY],
      ["RECONCILIATION_RUN", "reconciliation/daily", "Ledger matched blockchain balances", 4 * DAY]
    ].map(([action, target, details, offset], index) => ({ id: `audit-${index + 1}`, action, actorId: account.user.id, target, details, occurredAt: iso(startedAt - offset) })), { roles: true }],
    ["GET", /^\/admin\/markets$/, () => [...markets.values()].map((market) => ({ symbol: market.def.symbol, enabled: true, halted: false, makerFeeRate: 0.0008, takerFeeRate: FEE_RATE })), { roles: true }],
    ["GET", /^\/admin\/withdrawals\/pending$/, () => account.pendingAdminWithdrawals, { roles: true }],
    ["POST", /^\/admin\/withdrawals\/([^/]+)\/(approve|reject)$/, ([id, action], body) => {
      const index = account.pendingAdminWithdrawals.findIndex((item) => item.id === id);
      if (index === -1) fail(404, "No pending withdrawal with that ID.");
      if (action === "reject" && !String(body.reason ?? "").trim()) fail(400, "Give a reason for rejecting the withdrawal.");
      const [item] = account.pendingAdminWithdrawals.splice(index, 1);
      return { withdrawalId: item.id, clientRequestId: item.clientRequestId, userId: item.userId, assetCode: item.asset, networkCode: item.network, amount: item.amount, fee: item.fee, status: action === "approve" ? "APPROVED" : "REJECTED", broadcastTxHash: null };
    }, { roles: true }],
    ["GET", /^\/admin\/reconciliation$/, () => [
      { id: "recon-3", type: "LEDGER_VS_CHAIN", status: "CLEAN", scope: "BTC", difference: 0, createdAt: iso(startedAt - 4 * HOUR) },
      { id: "recon-2", type: "LEDGER_VS_CHAIN", status: "DISCREPANCY", scope: "ETH", difference: 0.0042, createdAt: iso(startedAt - 28 * HOUR) },
      { id: "recon-1", type: "LEDGER_INTERNAL", status: "CLEAN", scope: "ALL", difference: 0, createdAt: iso(startedAt - 52 * HOUR) }
    ], { roles: true }],
    ["GET", /^\/admin\/reconciliation\/discrepancies$/, () => [
      { id: "disc-1", reportId: "recon-2", severity: "MEDIUM", scope: "ETH", details: "Hot wallet holds 0.0042 ETH more than the ledger records.", difference: 0.0042, detectedAt: iso(startedAt - 28 * HOUR) }
    ], { roles: true }],
    ["GET", /^\/admin\/reconciliation\.csv$/, () => ({ csv: "id,type,status,scope,difference\nrecon-3,LEDGER_VS_CHAIN,CLEAN,BTC,0\nrecon-2,LEDGER_VS_CHAIN,DISCREPANCY,ETH,0.0042\n" }), { roles: true }]
  ];

  function backupCodes() {
    return Array.from({ length: 10 }, () => `${randomBytes(2).toString("hex")}-${randomBytes(2).toString("hex")}`);
  }

  /* ---- websockets ---- */

  function frame(text, opcode = 0x1) {
    const payload = Buffer.from(text);
    let header;
    if (payload.length < 126) header = Buffer.from([0x80 | opcode, payload.length]);
    else if (payload.length < 65_536) {
      header = Buffer.alloc(4);
      header[0] = 0x80 | opcode;
      header[1] = 126;
      header.writeUInt16BE(payload.length, 2);
    } else {
      header = Buffer.alloc(10);
      header[0] = 0x80 | opcode;
      header[1] = 127;
      header.writeBigUInt64BE(BigInt(payload.length), 2);
    }
    return Buffer.concat([header, payload]);
  }

  function sendEvent(client, event) {
    if (!client.socket.destroyed) client.socket.write(frame(JSON.stringify(event)));
  }

  function broadcast(path, event) {
    for (const client of sockets) if (client.path === path) sendEvent(client, event);
  }

  function decodeClientFrames(buffer) {
    const messages = [];
    let offset = 0;
    while (offset + 2 <= buffer.length) {
      const opcode = buffer[offset] & 0x0f;
      const masked = (buffer[offset + 1] & 0x80) !== 0;
      let length = buffer[offset + 1] & 0x7f;
      let cursor = offset + 2;
      if (length === 126) {
        if (cursor + 2 > buffer.length) break;
        length = buffer.readUInt16BE(cursor);
        cursor += 2;
      } else if (length === 127) {
        if (cursor + 8 > buffer.length) break;
        length = Number(buffer.readBigUInt64BE(cursor));
        cursor += 8;
      }
      const maskSize = masked ? 4 : 0;
      if (cursor + maskSize + length > buffer.length) break;
      let payload;
      if (masked) {
        const mask = buffer.subarray(cursor, cursor + 4);
        cursor += 4;
        payload = Buffer.allocUnsafe(length);
        for (let i = 0; i < length; i += 1) payload[i] = buffer[cursor + i] ^ mask[i % 4];
      } else {
        payload = buffer.subarray(cursor, cursor + length);
      }
      offset = cursor + length;
      messages.push({ opcode, text: opcode === 0x1 ? payload.toString("utf8") : "" });
    }
    return messages;
  }

  function topicEvent(topic, now) {
    const normalized = String(topic || "").trim().toUpperCase();
    if (normalized === "ALL/TICKERS") {
      const all = [...markets.values()].map((market) => ticker(market, now));
      return { type: "tickers", topic: "ALL/TICKERS", time: iso(now), payload: all };
    }
    const [rawSymbol, rawChannel] = normalized.split("/");
    if (!rawSymbol || !rawChannel) return null;
    const channel = rawChannel.toLowerCase();
    const market = markets.get(rawSymbol);
    if (!market) return null;
    const payload =
      channel === "ticker" ? ticker(market, now)
      : channel === "orderbook" ? orderBook(market, now)
      : channel === "trades" ? market.trades.slice(0, 50)
      : channel === "candles" ? market.bars.slice(-2).map((bar) => candle(market, bar, now))
      : null;
    return payload === null ? null : { type: channel, topic: normalized, time: iso(now), payload };
  }

  function marketEvent(symbol, channel, now) {
    const market = markets.get(symbol);
    if (!market) return null;
    const payload =
      channel === "ticker" ? ticker(market, now)
      : channel === "orderbook" ? orderBook(market, now)
      : channel === "trades" ? market.trades.slice(0, 50)
      : channel === "candles" ? market.bars.slice(-2).map((bar) => candle(market, bar, now))
      : null;
    return payload === null ? null : { type: channel, topic: `${symbol}/${channel.toUpperCase()}`, time: iso(now), payload };
  }

  const server = createServer(async (req, res) => {
    const url = new URL(req.url ?? "/", "http://mock.local");
    if (req.method === "OPTIONS") {
      send(req, res, 204);
      return;
    }
    if (url.pathname === "/health") {
      send(req, res, 200, { status: "UP", mock: true });
      return;
    }
    try {
      if (!url.pathname.startsWith(PREFIX)) fail(404, "Not found.");
      const path = url.pathname.slice(PREFIX.length);
      let matched = null;
      for (const route of routes) {
        if (route[0] !== req.method) continue;
        const match = route[1].exec(path);
        if (match) {
          matched = { route, groups: match.slice(1).map(decodeURIComponent) };
          break;
        }
      }
      if (!matched) fail(404, `No mock for ${req.method} ${url.pathname}.`);
      const [, , handler, options = {}] = matched.route;
      if (options.auth !== false) requireAuth(req);
      if (options.roles && !account.user.roles.includes("ADMIN")) fail(403, "Your account doesn't have permission to do that.", "Forbidden");
      const body = req.method === "GET" || req.method === "DELETE" ? await readBody(req).catch(() => ({})) : await readBody(req);
      const result = await handler(matched.groups, body, url, req);
      if (result && typeof result === "object" && "csv" in result && path.endsWith(".csv")) send(req, res, 200, result.csv, "text/csv");
      else send(req, res, 200, result);
    } catch (error) {
      if (error instanceof HttpError) send(req, res, error.status, { type: "about:blank", title: error.title, status: error.status, detail: error.message });
      else {
        console.error(error);
        send(req, res, 500, { title: "Internal Server Error", status: 500, detail: "The mock API hit an error." });
      }
    }
  });

  server.on("upgrade", (req, socket) => {
    const key = req.headers["sec-websocket-key"];
    const url = new URL(req.url ?? "/", "http://mock.local");
    const isMultiplex = url.pathname === "/ws/markets/stream";
    const marketMatch = /^\/ws\/markets\/([^/]+)\/(ticker|trades|orderbook|candles)$/.exec(url.pathname);
    const isTrading = url.pathname === "/ws/trading/orders" || url.pathname === "/ws/notifications";
    if (!key || (!isMultiplex && !marketMatch && !isTrading) || (marketMatch && !markets.has(decodeURIComponent(marketMatch[1]).toUpperCase()))) {
      socket.end("HTTP/1.1 404 Not Found\r\n\r\n");
      return;
    }
    const accept = createHash("sha1").update(`${key}258EAFA5-E914-47DA-95CA-C5AB0DC85B11`).digest("base64");
    socket.write(["HTTP/1.1 101 Switching Protocols", "Upgrade: websocket", "Connection: Upgrade", `Sec-WebSocket-Accept: ${accept}`, "", ""].join("\r\n"));
    socket.setNoDelay(true);
    const client = {
      socket,
      path: url.pathname,
      multiplex: isMultiplex,
      topics: new Set(),
      symbol: marketMatch ? decodeURIComponent(marketMatch[1]).toUpperCase() : null,
      channel: marketMatch ? marketMatch[2] : null
    };
    sockets.add(client);
    const drop = () => sockets.delete(client);
    socket.on("close", drop);
    socket.on("error", drop);
    socket.on("data", (buffer) => {
      for (const msg of decodeClientFrames(buffer)) {
        if (msg.opcode === 0x8) {
          socket.end(frame("", 0x8));
          drop();
          return;
        }
        if (msg.opcode === 0x9) {
          socket.write(frame("", 0xa));
          continue;
        }
        if (msg.opcode === 0x1 && client.multiplex && msg.text) {
          try {
            const control = JSON.parse(msg.text);
            const list = Array.isArray(control.topics) ? control.topics : [];
            if (control.op === "subscribe") {
              const now = Date.now();
              for (const raw of list) {
                const topic = String(raw || "").trim().toUpperCase();
                if (!topic || client.topics.has(topic)) continue;
                client.topics.add(topic);
                const event = topicEvent(topic, now);
                if (event) sendEvent(client, event);
              }
            } else if (control.op === "unsubscribe") {
              for (const raw of list) {
                client.topics.delete(String(raw || "").trim().toUpperCase());
              }
            } else if (control.op === "ping") {
              sendEvent(client, { type: "pong", topic: "STREAM", time: iso(Date.now()), payload: null });
            }
          } catch {
            // Ignore malformed mock control frames.
          }
        }
      }
    });
    sendEvent(client, { type: "connected", topic: isMultiplex ? "STREAM" : url.pathname, time: iso(Date.now()), payload: null });
    if (client.symbol) {
      const event = marketEvent(client.symbol, client.channel, Date.now());
      if (event) sendEvent(client, event);
    }
  });

  let beat = 0;
  const timer = setInterval(() => {
    const now = Date.now();
    for (const market of markets.values()) advance(market, now);
    matchRestingOrders(now);
    beat += 1;
    for (const client of sockets) {
      if (client.multiplex) {
        for (const topic of client.topics) {
          const event = topicEvent(topic, now);
          if (event) sendEvent(client, event);
        }
        if (beat % 15 === 0) {
          sendEvent(client, { type: "heartbeat", topic: "STREAM", time: iso(now), payload: null });
        }
      } else if (client.symbol) {
        const event = marketEvent(client.symbol, client.channel, now);
        if (event) sendEvent(client, event);
      } else if (beat % 15 === 0) {
        sendEvent(client, { type: "heartbeat", time: iso(now), payload: null });
      }
    }
  }, tickMs);
  timer.unref?.();

  return new Promise((resolve) => {
    server.listen(port, () => {
      if (log) console.log(`Helium mock API on http://localhost:${port} (synthetic data, start prices: ${start.source})`);
      resolve({
        port,
        close: () =>
          new Promise((done) => {
            clearInterval(timer);
            for (const client of sockets) client.socket.destroy();
            server.close(() => done());
          })
      });
    });
  });
}

if (process.argv[1] && resolve(fileURLToPath(import.meta.url)) === resolve(process.argv[1])) {
  void startMockApi();
}
