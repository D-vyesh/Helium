/**
 * Canvas colours for lightweight-charts. Charts paint to <canvas>, which cannot
 * read CSS variables, so these mirror the tokens in app/globals.css.
 */
export const chartColors = {
  up: "#2BD49A", // --buy
  down: "#FF5C6C", // --sell
  upFaded: "rgba(43, 212, 154, 0.32)",
  downFaded: "rgba(255, 92, 108, 0.32)",
  grid: "rgba(150, 170, 210, 0.07)",
  border: "rgba(150, 170, 210, 0.16)",
  text: "#93A0B4", // --mist
  crosshair: "rgba(238, 242, 248, 0.35)",
  ion: "#7CC4FF", // --ion
  pearl: "#EEF2F8",
  warn: "#F7C948",
  // Indicator overlays use the brand spectrum so they stay distinct from buy/sell.
  indicators: {
    sma: "#7CC4FF",
    ema: "#F7C948",
    bollinger: "rgba(124, 196, 255, 0.55)",
    bollingerFill: "rgba(124, 196, 255, 0.05)",
    rsi: "#A78BFA",
    macd: "#36D6E7",
    signal: "#F7C948",
    histogramUp: "rgba(43, 212, 154, 0.55)",
    histogramDown: "rgba(255, 92, 108, 0.55)"
  },
  /**
   * Categorical hues for part-to-whole charts (portfolio allocation), in fixed
   * order. Validated for colour-vision deficiency on the dark card surface
   * (#0B1220): worst adjacent CVD ΔE 11.1, normal-vision ΔE 20.1, all ≥ 3:1.
   * Green and red are left out so allocation never reads as profit or loss.
   * Anything past six assets folds into `other`.
   */
  categorical: ["#338CED", "#E76624", "#00A888", "#D28E05", "#E24D8B", "#9887EF"],
  other: "#5B6578"
} as const;
