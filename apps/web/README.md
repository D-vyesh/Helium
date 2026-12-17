# Helium web

The Helium exchange frontend: Next.js 15 (App Router), React 19, Tailwind 3, TanStack Query 5, Radix primitives and lightweight-charts.

## Run it

From the repository root (an npm workspace):

```bash
npm ci
npm run web:dev     # http://localhost:3000, talks to the backend on :8080
npm run web:mock    # http://localhost:3100, talks to an in-memory mock API on :8090
```

`web:mock` needs no Java, Postgres or Redis. Everything it shows is synthetic. Any email logs in; an email containing `admin` gets the admin pages. It builds into `.next-mock/`, so it can run next to `web:dev`.

### Environment

| Variable | Default | What it does |
|---|---|---|
| `NEXT_PUBLIC_HELIUM_API_BASE_URL` | none, required | REST API origin, for example `http://localhost:8080` |
| `NEXT_PUBLIC_HELIUM_WS_BASE_URL` | the API origin with a `ws://` or `wss://` scheme | WebSocket origin for market and account streams |

Copy `.env.example` to `.env.local` and adjust. `web:mock` sets both for you.

## Checks

| Command (repo root) | What it runs |
|---|---|
| `npm run lint` | ESLint |
| `npm run typecheck` | `tsc --noEmit`, including the compile-time API and component contracts in `tests/contracts/` |
| `npm test` | Vitest unit tests in `tests/unit/`: order maths, candles and timeframes, indicators, formatters, the post-login redirect guard, portfolio allocation and wallet valuation, and that every linked route has a page |
| `npm run test:e2e` | Playwright smoke tests in `testing/e2e/` against `web:mock`, at desktop and phone sizes: every page loads without script errors or sideways scrolling and passes axe (WCAG 2.1 A/AA, serious and critical), plus the convert, preferences, withdrawal-confirmation and admin-reject flows |
| `npm run build` | Production build (`output: "standalone"`) |

Locally the browser tests use the installed Microsoft Edge (`BROWSER_CHANNEL=chrome` for Chrome). They reuse a running `web:mock`; restart it for a clean mock state.

`node testing/e2e/capture-screenshots.mjs <page …>` saves design-review screenshots of `web:mock` pages to `testing/e2e/screenshots/`.

## Layout

```
app/
  (marketing)/      the public homepage
  (auth)/           log in, sign up, password reset, email verification
  (app)/            signed-in pages behind one shell and session gate:
                    dashboard, markets, trade, convert, wallet (deposit, withdraw,
                    withdraw/confirm), orders, trades, settings, admin
components/
  ui/               design-system primitives (Button, Card, DataTable, Dialog, Tabs, …)
  layout/           app shell, command palette, notifications, session gate
  charts/           price chart (lightweight-charts), its TradingView credit
  brand/            the Helium mark
features/<area>/    pages' building blocks and pure logic, one folder per area
lib/                API client and types, WebSocket streams, query keys,
                    candle and indicator maths, formatters, chart colours
```

## Design system: Spectral Glass

- **Surfaces:** dark graphite-blue canvas with three glass elevations (`.panel`, `.panel-raised`, `.well`). Blur is used only on the shell, popovers and dialogs (`.glass`). It turns off under `prefers-reduced-transparency`, and borders strengthen under `prefers-contrast: more`.
- **Colour:** pearl for primary text and the primary button, mist for secondary text, ion for focus and links, green and red only for buy/sell and gains/losses, amber for warnings. The helium emission-spectrum colours belong to the brand (logo, homepage hero, active nav hairline) and nowhere else.
- **Type:** IBM Plex Sans with tabular figures (`.num`) for every price and amount; IBM Plex Mono only for addresses, hashes and keys. Both are self-hosted through `next/font/local`.
- **Charts:** series colours come from `lib/theme/chart-colors.ts`, a palette checked for colour-vision deficiency on the dark surface. Colour follows the asset, never its rank.
- **Live charts:** each price update patches only the newest bar, and the view is re-fitted only for a new symbol or timeframe, so a user's zoom survives live data. The TradingView logo is off the plot; keep `ChartCredit` beside every chart, because the library's licence asks for that link (see `THIRD_PARTY_NOTICES.md`).

## Not built yet

- **Admin governance queue.** The maker-checker endpoints exist (`/api/v1/admin/governance/approvals`), but no page calls them yet.

The backend now serves candles for all 9 timeframes. The chart still rolls 1-minute candles up itself if a timeframe request fails, and the mock API (`testing/e2e/mock-api.mjs`) serves only 1-minute candles, so that fallback is what you see in `web:mock`.
