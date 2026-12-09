const EMPTY = "—";

function isMissing(value: number | null | undefined): value is null | undefined {
  return value === null || value === undefined || Number.isNaN(value);
}

export function formatAmount(value: number | null | undefined, maxFractionDigits = 8): string {
  if (isMissing(value)) {
    return EMPTY;
  }
  return new Intl.NumberFormat("en-US", { maximumFractionDigits: maxFractionDigits }).format(value);
}

/** Amount with exactly `digits` decimals, so columns of sizes line up. */
export function formatFixed(value: number | null | undefined, digits: number): string {
  if (isMissing(value)) {
    return EMPTY;
  }
  return new Intl.NumberFormat("en-US", { minimumFractionDigits: digits, maximumFractionDigits: digits }).format(value);
}

/** Price with a precision that suits its magnitude (BTC ≈ 2 dp, small caps ≈ 6 dp). */
export function formatPrice(value: number | null | undefined): string {
  if (isMissing(value)) {
    return EMPTY;
  }
  const abs = Math.abs(value);
  const digits = abs >= 1000 ? 2 : abs >= 1 ? 4 : abs >= 0.01 ? 6 : 8;
  return new Intl.NumberFormat("en-US", { minimumFractionDigits: Math.min(2, digits), maximumFractionDigits: digits }).format(value);
}

export function formatUsd(value: number | null | undefined, maxFractionDigits = 2): string {
  if (isMissing(value)) {
    return EMPTY;
  }
  return new Intl.NumberFormat("en-US", {
    style: "currency",
    currency: "USD",
    minimumFractionDigits: Math.min(2, maxFractionDigits),
    maximumFractionDigits: maxFractionDigits
  }).format(value);
}

export function formatPercent(value: number | null | undefined, fractionDigits = 2): string {
  if (isMissing(value)) {
    return EMPTY;
  }
  const sign = value > 0 ? "+" : "";
  return `${sign}${value.toFixed(fractionDigits)}%`;
}

/** Compact notation for large volumes: 1.2M, 340K. */
export function formatCompact(value: number | null | undefined): string {
  if (isMissing(value)) {
    return EMPTY;
  }
  return new Intl.NumberFormat("en-US", { notation: "compact", maximumFractionDigits: 2 }).format(value);
}

/** "PARTIALLY_FILLED" → "Partially filled". */
export function humanize(value: string | null | undefined): string {
  if (!value) {
    return EMPTY;
  }
  const words = value.replace(/[_-]+/g, " ").trim().toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

export function shortDate(value: string) {
  return new Intl.DateTimeFormat("en-US", {
    month: "short",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit"
  }).format(new Date(value));
}

export function shortTime(value: string) {
  return new Intl.DateTimeFormat("en-US", {
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hour12: false
  }).format(new Date(value));
}

/** Shortens long identifiers such as addresses and hashes: 0x12ab…9f3c. */
export function truncateMiddle(value: string, head = 6, tail = 4): string {
  if (value.length <= head + tail + 1) {
    return value;
  }
  return `${value.slice(0, head)}…${value.slice(-tail)}`;
}
