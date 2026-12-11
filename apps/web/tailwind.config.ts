import type { Config } from "tailwindcss";

/**
 * Spectral Glass design tokens.
 * Colours are HSL triplets defined in app/globals.css so opacity modifiers
 * (e.g. `bg-buy/15`) work everywhere.
 */
const token = (name: string) => `hsl(var(--${name}) / <alpha-value>)`;

const config: Config = {
  darkMode: ["class"],
  content: [
    "./app/**/*.{ts,tsx}",
    "./components/**/*.{ts,tsx}",
    "./features/**/*.{ts,tsx}",
    "./lib/**/*.{ts,tsx}"
  ],
  theme: {
    extend: {
      colors: {
        background: token("background"),
        foreground: token("foreground"),
        muted: token("muted"),
        "muted-foreground": token("muted-foreground"),
        border: token("border"),
        input: token("input"),
        ring: token("ring"),
        card: token("card"),
        "card-foreground": token("card-foreground"),
        primary: token("primary"),
        "primary-foreground": token("primary-foreground"),
        accent: token("accent"),
        "accent-foreground": token("accent-foreground"),
        success: token("success"),
        danger: token("danger"),
        warning: token("warning"),
        pearl: token("pearl"),
        mist: token("mist"),
        ion: token("ion"),
        buy: token("buy"),
        sell: token("sell"),
        canvas: token("canvas"),
        he: {
          447: "#5A4BFF",
          471: "#3D8BFF",
          492: "#36D6E7",
          501: "#5BF0A1",
          587: "#F7C948",
          667: "#FF5B5B",
          706: "#A3123A"
        }
      },
      fontFamily: {
        sans: ["var(--font-sans)", "ui-sans-serif", "system-ui", "sans-serif"],
        mono: ["var(--font-mono)", "ui-monospace", "SFMono-Regular", "Menlo", "monospace"]
      },
      fontSize: {
        micro: ["0.75rem", { lineHeight: "1.35" }],
        "body-sm": ["0.8125rem", { lineHeight: "1.5" }],
        "title-lg": ["1.25rem", { lineHeight: "1.3", fontWeight: "600", letterSpacing: "-0.01em" }],
        "display-md": ["2rem", { lineHeight: "1.12", fontWeight: "600", letterSpacing: "-0.02em" }],
        "display-lg": ["2.75rem", { lineHeight: "1.05", fontWeight: "600", letterSpacing: "-0.028em" }],
        "display-xl": ["3.75rem", { lineHeight: "1.02", fontWeight: "600", letterSpacing: "-0.035em" }]
      },
      spacing: {
        18: "4.5rem",
        22: "5.5rem",
        30: "7.5rem"
      },
      borderRadius: {
        // Radius follows hierarchy: shell > panel > control > inner element.
        shell: "var(--radius-shell)",
        xl: "var(--radius-shell)",
        lg: "var(--radius-panel)",
        md: "var(--radius-control)",
        sm: "var(--radius-inner)"
      },
      boxShadow: {
        panel: "inset 0 1px 0 rgb(255 255 255 / 0.08), 0 1px 0 rgb(0 0 0 / 0.35), 0 16px 40px -20px rgb(0 0 0 / 0.7)",
        lift: "inset 0 1px 0 rgb(255 255 255 / 0.14), 0 24px 64px -24px rgb(0 0 0 / 0.85)",
        pearl: "inset 0 1px 0 rgb(255 255 255 / 0.9), inset 0 -1px 0 rgb(15 23 42 / 0.25), 0 1px 2px rgb(0 0 0 / 0.4)"
      },
      keyframes: {
        "fade-in": {
          "0%": { opacity: "0" },
          "100%": { opacity: "1" }
        },
        "sheet-up": {
          "0%": { transform: "translateY(16px)", opacity: "0" },
          "100%": { transform: "translateY(0)", opacity: "1" }
        },
        "sheet-left": {
          "0%": { transform: "translateX(-16px)", opacity: "0" },
          "100%": { transform: "translateX(0)", opacity: "1" }
        },
        "scale-in": {
          "0%": { transform: "scale(0.97)", opacity: "0" },
          "100%": { transform: "scale(1)", opacity: "1" }
        },
        shimmer: {
          "0%": { backgroundPosition: "-200% 0" },
          "100%": { backgroundPosition: "200% 0" }
        },
        "line-in": {
          "0%": { transform: "scaleY(0)", opacity: "0" },
          "100%": { transform: "scaleY(1)", opacity: "1" }
        },
        "tick-up": {
          "0%": { color: "hsl(var(--buy))" },
          "100%": { color: "inherit" }
        },
        "tick-down": {
          "0%": { color: "hsl(var(--sell))" },
          "100%": { color: "inherit" }
        }
      },
      animation: {
        "fade-in": "fade-in 160ms ease-out both",
        "sheet-up": "sheet-up 220ms cubic-bezier(0.2, 0.8, 0.2, 1) both",
        "sheet-left": "sheet-left 220ms cubic-bezier(0.2, 0.8, 0.2, 1) both",
        "scale-in": "scale-in 160ms cubic-bezier(0.2, 0.8, 0.2, 1) both",
        shimmer: "shimmer 1.8s linear infinite",
        "line-in": "line-in 900ms cubic-bezier(0.2, 0.8, 0.2, 1) both",
        "tick-up": "tick-up 220ms ease-out",
        "tick-down": "tick-down 220ms ease-out"
      }
    }
  },
  plugins: []
};

export default config;
