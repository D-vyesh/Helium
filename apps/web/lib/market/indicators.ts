/**
 * Technical indicators over closing prices. Each returns an array aligned with
 * the input; positions before the indicator has enough data are `null`.
 */

export type Series = (number | null)[];

export function sma(values: readonly number[], period: number): Series {
  const out: Series = new Array(values.length).fill(null);
  if (period <= 0) return out;
  let sum = 0;
  for (let index = 0; index < values.length; index += 1) {
    sum += values[index];
    if (index >= period) sum -= values[index - period];
    if (index >= period - 1) out[index] = sum / period;
  }
  return out;
}

/** Exponential moving average, seeded with the simple average of the first `period` values. */
export function ema(values: readonly number[], period: number): Series {
  const out: Series = new Array(values.length).fill(null);
  if (period <= 0 || values.length < period) return out;
  const k = 2 / (period + 1);
  let previous = values.slice(0, period).reduce((total, value) => total + value, 0) / period;
  out[period - 1] = previous;
  for (let index = period; index < values.length; index += 1) {
    previous = values[index] * k + previous * (1 - k);
    out[index] = previous;
  }
  return out;
}

/** Bollinger Bands: SMA ± `multiplier` population standard deviations. */
export function bollinger(values: readonly number[], period = 20, multiplier = 2) {
  const middle = sma(values, period);
  const upper: Series = new Array(values.length).fill(null);
  const lower: Series = new Array(values.length).fill(null);
  for (let index = period - 1; index < values.length; index += 1) {
    const mean = middle[index];
    if (mean === null) continue;
    let variance = 0;
    for (let offset = index - period + 1; offset <= index; offset += 1) {
      variance += (values[offset] - mean) ** 2;
    }
    const deviation = Math.sqrt(variance / period);
    upper[index] = mean + multiplier * deviation;
    lower[index] = mean - multiplier * deviation;
  }
  return { middle, upper, lower };
}

/** Relative Strength Index with Wilder's smoothing. */
export function rsi(values: readonly number[], period = 14): Series {
  const out: Series = new Array(values.length).fill(null);
  if (values.length <= period) return out;
  let gain = 0;
  let loss = 0;
  for (let index = 1; index <= period; index += 1) {
    const change = values[index] - values[index - 1];
    if (change >= 0) gain += change;
    else loss -= change;
  }
  gain /= period;
  loss /= period;
  out[period] = loss === 0 ? 100 : 100 - 100 / (1 + gain / loss);
  for (let index = period + 1; index < values.length; index += 1) {
    const change = values[index] - values[index - 1];
    gain = (gain * (period - 1) + Math.max(change, 0)) / period;
    loss = (loss * (period - 1) + Math.max(-change, 0)) / period;
    out[index] = loss === 0 ? 100 : 100 - 100 / (1 + gain / loss);
  }
  return out;
}

/** MACD line (fast EMA − slow EMA), its signal EMA, and the histogram between them. */
export function macd(values: readonly number[], fast = 12, slow = 26, signalPeriod = 9) {
  const fastLine = ema(values, fast);
  const slowLine = ema(values, slow);
  const line: Series = values.map((_, index) => {
    const f = fastLine[index];
    const s = slowLine[index];
    return f === null || s === null ? null : f - s;
  });
  const firstDefined = line.findIndex((value) => value !== null);
  const signal: Series = new Array(values.length).fill(null);
  if (firstDefined >= 0) {
    const defined = line.slice(firstDefined) as number[];
    const signalTail = ema(defined, signalPeriod);
    signalTail.forEach((value, offset) => {
      signal[firstDefined + offset] = value;
    });
  }
  const histogram: Series = line.map((value, index) => {
    const s = signal[index];
    return value === null || s === null ? null : value - s;
  });
  return { line, signal, histogram };
}
