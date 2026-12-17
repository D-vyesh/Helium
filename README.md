<a id="top"></a>

<div align="center">

<img src="docs/assets/banner.svg" alt="HELIUM — spot crypto trading with every balance accounted for" width="100%" />

<h3>A crypto exchange built the way real exchanges are built.</h3>

<p>
A price-time-priority matching engine · a double-entry ledger as the single source of truth ·<br/>
real Bitcoin, Ethereum and Solana custody behind pluggable signers · and the production plumbing around it.
</p>

<p>
<a href="https://helium.divyesh.site"><img src="https://img.shields.io/badge/▶_Live_demo-helium.divyesh.site-f5c542?style=for-the-badge&labelColor=0c1426" alt="Live demo" /></a>
<a href="#-quick-start"><img src="https://img.shields.io/badge/Run_it_locally-30_seconds-34d399?style=for-the-badge&labelColor=0c1426" alt="Run it locally" /></a>
<a href="#%EF%B8%8F-architecture"><img src="https://img.shields.io/badge/Architecture-deep_dive-5aa2ff?style=for-the-badge&labelColor=0c1426" alt="Architecture" /></a>
</p>

[![CI](https://github.com/D-vyesh/Helium/actions/workflows/ci.yml/badge.svg)](https://github.com/D-vyesh/Helium/actions/workflows/ci.yml)
[![CD](https://github.com/D-vyesh/Helium/actions/workflows/cd.yml/badge.svg)](https://github.com/D-vyesh/Helium/actions/workflows/cd.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-f5c542.svg)](LICENSE)
[![Last commit](https://img.shields.io/github/last-commit/D-vyesh/Helium?color=5aa2ff)](https://github.com/D-vyesh/Helium/commits/main)
![Java 21](https://img.shields.io/badge/Java_21-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot 3.5](https://img.shields.io/badge/Spring_Boot_3.5-6DB33F?logo=springboot&logoColor=white)
![Next.js 15](https://img.shields.io/badge/Next.js_15-000000?logo=nextdotjs&logoColor=white)
![React 19](https://img.shields.io/badge/React_19-20232A?logo=react&logoColor=61DAFB)
![TypeScript](https://img.shields.io/badge/TypeScript-3178C6?logo=typescript&logoColor=white)
![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL_16-4169E1?logo=postgresql&logoColor=white)
![Redis 7](https://img.shields.io/badge/Redis_7-DC382D?logo=redis&logoColor=white)
![Kubernetes](https://img.shields.io/badge/Kubernetes-326CE5?logo=kubernetes&logoColor=white)
![Terraform](https://img.shields.io/badge/Terraform-7B42BC?logo=terraform&logoColor=white)

<br/>

<img src="docs/assets/ticker.svg" alt="HELIUM feature tape" width="100%" />

</div>

<br/>

<details>
<summary><b>📑 Table of contents</b></summary>

<br/>

- [At a glance](#-at-a-glance)
- [Why HELIUM](#-why-helium)
- [Guarantees](#-guarantees)
- [Screenshots](#-screenshots)
- [Features](#-features)
- [Architecture](#%EF%B8%8F-architecture)
- [Quick start](#-quick-start)
- [API at a glance](#-api-at-a-glance)
- [Quality & testing](#-quality--testing)
- [Infrastructure & operations](#%EF%B8%8F-infrastructure--operations)
- [Repository layout](#-repository-layout)
- [Roadmap](#%EF%B8%8F-roadmap)
- [FAQ](#-faq)
- [Contributing](#-contributing) · [License](#-license)

</details>

## ✨ At a glance

<table>
<tr>
<td align="center" width="16%"><h3>~72k</h3><sub>lines of Java&nbsp;+&nbsp;TypeScript</sub></td>
<td align="center" width="16%"><h3>10</h3><sub>bounded-context modules</sub></td>
<td align="center" width="16%"><h3>148</h3><sub>REST endpoints, plus 5 WebSocket streams</sub></td>
<td align="center" width="16%"><h3>43</h3><sub>versioned Flyway migrations</sub></td>
<td align="center" width="16%"><h3>380+</h3><sub>tests: 315 backend (JUnit&nbsp;+&nbsp;Testcontainers), 67 frontend</sub></td>
<td align="center" width="16%"><h3>3</h3><sub>blockchains: BTC · ETH · SOL</sub></td>
</tr>
</table>

HELIUM is a spot exchange for **USDT markets** (BTC-USDT, ETH-USDT and SOL-USDT today). It covers the whole product: opening an account, two-step sign-in, deposits from the chain, a live trading terminal, settlement into a ledger, withdrawals through an approval and signing pipeline, and the admin and compliance tools needed to run it.

The project is about **getting money right**. Every balance is a ledger posting. Every trade settles atomically or not at all. Every withdrawal passes explicit gates. Every privileged action is audited.

<img src="docs/assets/divider.svg" alt="" width="100%" />

## 💡 Why HELIUM

<table>
<tr>
<td width="33%" valign="top">

### 🧾 Money is never wrong

Balances are never stored and edited. They are **derived from immutable, balanced postings**: the database rejects any update or delete on ledger rows, and every transaction must have equal debits and credits for each asset. Reconciliation and proof of liabilities come from the same data.

</td>
<td width="33%" valign="top">

### ⛓️ Real chains, real keys

Deposits and withdrawals run against **real Bitcoin, Ethereum and Solana nodes**. Transactions are built as BIP-174 PSBTs, EIP-1559 transactions and Solana versioned transactions. They are signed by **AWS KMS, HashiCorp Vault, an offline air-gap flow, or your own HSM/MPC service**, and credited only when several RPC providers agree.

</td>
<td width="33%" valign="top">

### 🚀 Runs like production

Built as a modular monolith with a transactional outbox, Redis-backed sessions and fan-out, OpenTelemetry tracing, Prometheus and Grafana, SLOs, chaos scripts, and a **Terraform + k3s deployment on AWS for about $33 a month**. It is live at **[helium.divyesh.site](https://helium.divyesh.site)**.

</td>
</tr>
</table>

<img src="docs/assets/divider.svg" alt="" width="100%" />

## 🔒 Guarantees

These are not aspirations. Each rule below is enforced in code, and the table links to where.

| # | Guarantee | Enforced by |
|:-:|---|---|
| 1 | **Every ledger transaction balances.** Debits equal credits for every asset, or the transaction is rejected. | [`LedgerTransaction`](backend/helium-core/modules/ledger/src/main/java/com/helium/core/ledger/domain/LedgerTransaction.java) |
| 2 | **The ledger is append-only.** Postgres triggers reject any `UPDATE` or `DELETE` on transactions, posting lines and idempotency records. | [`V1__ledger_foundation.sql`](backend/helium-core/app/src/main/resources/db/migration/V1__ledger_foundation.sql) |
| 3 | **Funds are reserved before an order can match**, and a trade settles through the ledger or is not marked settled (fail-closed). | `trading` module · [`OrderLifecycleInvariantChecker`](backend/helium-core/modules/trading/src/main/java/com/helium/core/trading/application/OrderLifecycleInvariantChecker.java) |
| 4 | **Each market has exactly one writer**, even with many replicas: matching runs under a transaction-scoped Postgres advisory lock per market. | [`SubmitOrderService`](backend/helium-core/modules/matching/src/main/java/com/helium/core/matching/application/SubmitOrderService.java) |
| 5 | **Matching is reproducible.** Every execution gets a per-market sequence number and a deterministic, length-prefixed SHA-256 hash. | [`MatchingSequenceService`](backend/helium-core/modules/matching/src/main/java/com/helium/core/matching/application/MatchingSequenceService.java) · [`MatchingHash`](backend/helium-core/modules/matching/src/main/java/com/helium/core/matching/application/MatchingHash.java) |
| 6 | **One lying or lagging node cannot credit a deposit.** Observations are cross-checked across an RPC provider pool, and reorgs become operator incidents. | [`BlockchainObservationConsensusService`](backend/helium-core/modules/wallet/src/main/java/com/helium/core/wallet/application/BlockchainObservationConsensusService.java) · [`CanonicalChainReorgIntegrationTest`](backend/helium-core/app/src/test/java/com/helium/core/wallet/certification/CanonicalChainReorgIntegrationTest.java) |
| 7 | **No double-spends from our own wallets.** Ethereum nonces are leased with a TTL, and Bitcoin UTXOs are locked while a withdrawal uses them. | [`EthereumNonceAllocator`](backend/helium-core/modules/wallet/src/main/java/com/helium/core/wallet/application/EthereumNonceAllocator.java) · [`BtcUtxoLock`](backend/helium-core/modules/wallet/src/main/java/com/helium/core/wallet/domain/BtcUtxoLock.java) |
| 8 | **Signed API requests cannot be replayed.** HMAC-SHA256 over the canonical request, a 5-minute timestamp window, and single-use nonces. | [`ApiKeyAuthenticationFilter`](backend/helium-core/app/src/main/java/com/helium/core/app/api/ApiKeyAuthenticationFilter.java) · [`ApiKeyNonceService`](backend/helium-core/app/src/main/java/com/helium/core/app/api/ApiKeyNonceService.java) |
| 9 | **Events are never lost.** Domain events commit in the same database transaction as the state change that caused them, through a transactional outbox. | [`OutboxPublisher`](backend/helium-core/modules/outbox/src/main/java/com/helium/core/outbox/application/OutboxPublisher.java) |

<p align="right"><a href="#top">↑ back to top</a></p>

## 📸 Screenshots

<div align="center">

**Trading terminal**

<img src="docs/assets/screenshots/trade-desktop.png" alt="Trading terminal" width="100%" />

</div>

<table>
<tr>
<td width="50%"><b>Dashboard</b><br/><img src="docs/assets/screenshots/dashboard-desktop.png" alt="Dashboard" /></td>
<td width="50%"><b>Wallet</b><br/><img src="docs/assets/screenshots/wallet-desktop.png" alt="Wallet" /></td>
</tr>
<tr>
<td width="50%"><b>Convert</b><br/><img src="docs/assets/screenshots/convert-desktop.png" alt="Convert" /></td>
<td width="50%"><b>Security settings</b><br/><img src="docs/assets/screenshots/security-desktop.png" alt="Security settings" /></td>
</tr>
<tr>
<td width="50%"><b>Admin reconciliation</b><br/><img src="docs/assets/screenshots/reconciliation-desktop.png" alt="Admin reconciliation" /></td>
<td width="50%"><b>Landing page</b><br/><img src="docs/assets/screenshots/home-desktop.png" alt="Landing page" /></td>
</tr>
</table>

<details>
<summary><b>📱 Mobile views</b></summary>
<br />
<p align="center">
<img src="docs/assets/screenshots/trade-mobile.png" alt="Trade (mobile)" width="30%" />
&nbsp;
<img src="docs/assets/screenshots/dashboard-mobile.png" alt="Dashboard (mobile)" width="30%" />
&nbsp;
<img src="docs/assets/screenshots/wallet-mobile.png" alt="Wallet (mobile)" width="30%" />
</p>
</details>

<img src="docs/assets/divider.svg" alt="" width="100%" />

## 🚀 Features

<details open>
<summary><b>⚡ Trading & matching engine</b></summary>

<br />

- **Price-time priority order book** with sequence-numbered executions and a deterministic hash for every match
- **Order types:** `MARKET`, `LIMIT`, `STOP_LIMIT`, `POST_ONLY`
- **Time in force:** `GTC`, `IOC`, `FOK`, `DAY`, with a scheduler that expires day orders at market close
- **Self-trade prevention:** a taker never fills against its owner's resting orders
- **Order preview:** fee estimates and funds-held calculations before you submit
- **Risk controls:** per-user risk limits, a real-time [risk surveillance engine](backend/helium-core/modules/trading/src/main/java/com/helium/core/trading/application/RiskSurveillanceEngine.java), and [market circuit breakers](backend/helium-core/modules/trading/src/main/java/com/helium/core/trading/application/MarketCircuitBreaker.java) with admin halt and resume
- **Fees:** per-market maker/taker fees (0.1% by default), tiered fee schedules and a market-maker program service
- **Idempotency keys** on order placement

</details>

<details open>
<summary><b>📒 Double-entry ledger</b>, the financial source of truth</summary>

<br />

- Accounts, balanced posting lines and balance snapshots, with immutability enforced by database triggers
- Funds reservation and release, trade settlement, fee accounting, and treasury and insurance fund accounting
- **Proof of liabilities:** a SHA-256 **Merkle root** of customer balances per asset (`GET /api/v1/transparency/proof-of-reserves`), designed to be paired with an external reserve attestation
- Daily automated reconciliation, plus manual reconciliation against the chain from the admin console

</details>

<details open>
<summary><b>🔐 Custody & multi-chain wallets</b></summary>

<br />

- **HD wallet** address derivation with network profiles, QR codes for deposit addresses, and a Solana deposit-address pool
- **Bitcoin:** PSBTs encoded and decoded by a hand-written [BIP-174 implementation](backend/helium-core/modules/wallet/src/main/java/com/helium/core/wallet/application/Bip174Psbt.java), with UTXO locking
- **Ethereum:** EIP-1559 transactions with a leased nonce allocator
- **Solana:** versioned transactions with durable nonces
- **Pluggable signers** behind one [`CustodyProviderRouter`](backend/helium-core/modules/wallet/src/main/java/com/helium/core/wallet/application/CustodyProviderRouter.java), which refuses unhealthy providers:

  | Signer | How it signs |
  |---|---|
  | **AWS KMS** | KMS `Sign` through the AWS SDK |
  | **HashiCorp Vault** | Vault Transit `/v1/transit/sign` |
  | **Offline (air-gapped)** | writes a signing request file, then waits for a signature file to come back |
  | **Remote signer** | a generic HTTP contract for your own HSM or MPC service |
  | **Local dev HD** | an in-process signer for local, test and certification profiles only |

- **Hot/cold wallet split** with a sweep policy, key rotation, and deposit sweeping into treasury accounts
- **RPC provider pool** with circuit breakers, multi-provider consensus, reorg detection, stuck-transaction monitoring and consistency incidents for operators
- **Deposit lifecycle:** detection → confirmations → credit
- **Withdrawal pipeline:** request → email confirmation → 2FA → address allowlist → admin approval → transaction built → custody signature → broadcast → on-chain confirmations, with reorgs handled explicitly ([state machine below](#life-of-a-withdrawal))

</details>

<details open>
<summary><b>🛡️ Security & identity</b></summary>

<br />

- **Argon2id** password hashing (BCrypt accepted for legacy hashes), a password policy, and login throttling with attempt history
- **TOTP two-step verification** with backup codes and replay protection, email verification and password reset
- JWT access tokens with **rotating refresh tokens**, server-side sessions cached in Redis, and session invalidation broadcast across nodes
- **Signed API keys:** read, trade and withdraw scopes, IP allowlists, HMAC-SHA256 request signing, single-use nonces and 90-day expiry
- **Withdrawal address allowlist** that users manage themselves, with a 24-hour cooldown for new addresses and TOTP to change enforcement
- Rate limiting, correlation IDs, structured request logs, and a production-readiness validator that refuses to boot with unsafe settings
- Roles, permissions, organisations and institutional accounts, with **maker-checker governance approvals** for sensitive admin commands

</details>

<details>
<summary><b>📈 Real-time market data</b></summary>

<br />

- **Live reference prices** streamed from Binance over one combined WebSocket (book ticker, 100 ms depth, aggregate trades, mini ticker and 1-minute klines), with REST refresh and exponential-backoff reconnects
- **Trade-driven prices:** every trade updates the last price at once. Slower ticker frames never overwrite a fresher trade price
- **Candles at 9 intervals** (`1m` to `1M`): 1-minute candles come from the stream, and higher intervals are fetched on demand and cached in Redis with one upstream request per symbol and interval
- **Batched fan-out:** tickers, trades and candles are flushed every 50 ms, order books every 100 ms (depth 25) and the market list every 250 ms
- **One multiplexed stream**, `/ws/markets/stream`, with topic subscribe and unsubscribe, a snapshot on subscribe, heartbeats, and drop-oldest queues so a slow client never stalls the server
- Authenticated `/ws/trading/orders` and `/ws/notifications` streams, fanned out across replicas through Redis pub/sub
- Helium's own projectors for tickers, candles, trades and book deltas, built from sequenced matching events, with a replay service

</details>

<details>
<summary><b>🏛️ Compliance, audit & operations</b></summary>

<br />

- **Compliance:** sanctions screening at registration, a pluggable AML/KYC provider, suspicious-activity reports, a jurisdiction rule engine and regulatory exports
- **Immutable audit log** with a SIEM integration port, and audit search for admins
- **Admin console:** a withdrawal approval queue, users, markets and fees, custody and RPC health, blockchain incidents, stuck broadcasts, the audit log, and reconciliation
- **Emergency controls:** system freeze, account freeze, market halts and legal holds
- **Email** through Resend or SMTP, picked automatically, with plain-text and HTML templates for verification, password reset, security alerts, withdrawal confirmation and governance notices
- **Engagement:** a notification centre, price alerts, watchlists, user preferences and an account activity feed

</details>

<details>
<summary><b>🎨 Web app: the "Spectral Glass" design system</b></summary>

<br />

- Next.js 15 App Router, React 19, TanStack Query 5, Zustand 5, Radix primitives, React Hook Form and Zod
- **A professional trading terminal:** TradingView lightweight-charts with indicators and 9 timeframes, a live order book, recent trades, and an order ticket
- **60 fps under load:** one shared, reference-counted WebSocket per tab, and live updates buffered and committed to the store **once per animation frame**
- **Keyboard first:** `Ctrl K` command palette, `/` to search, `?` for help, `B` / `S` to switch side, `Ctrl Enter` to submit an order, `Esc` to close
- Pages for the dashboard, markets, convert, wallet (deposit, withdraw, confirm, allowlist), open orders and history, trades, settings (security, API keys, preferences, alerts) and admin
- **Accessible:** every page passes axe WCAG 2.1 A/AA checks at desktop and phone sizes. The UI respects `prefers-reduced-transparency` and `prefers-contrast`, and the chart palette is checked for colour-vision deficiency
- IBM Plex Sans with tabular figures for every number, self-hosted through `next/font`

</details>

<img src="docs/assets/divider.svg" alt="" width="100%" />

## 🏗️ Architecture

HELIUM is a **modular monolith**: one deployable Spring Boot application, split into bounded-context modules. Each module has its own `domain`, `application` and `infrastructure` layers. Gradle project dependencies keep the [dependency rules](docs/module-boundaries/dependency-rules.md) between modules. You get the operational simplicity of a monolith, and a clear path to extract a service later.

```mermaid
flowchart LR
    subgraph Client
        WEB["Next.js 15 web app"]
        BOT["API-key clients / bots"]
    end

    subgraph Edge
        NGX["Ingress · TLS"]
    end

    subgraph Core["helium-core · Spring Boot 3.5 · Java 21"]
        direction TB
        API["REST + WebSocket gateway<br/>JWT · sessions · HMAC API keys · rate limits"]
        AUTH["auth-user"]
        TRD["trading"]
        MATCH["matching"]
        MD["market-data"]
        LEDGER["ledger"]
        WAL["wallet / custody"]
        ADM["admin"]
        CMP["compliance-lite"]
        AUD["audit"]
        OUT["outbox"]
    end

    subgraph Data
        PG[("PostgreSQL 16")]
        RD[("Redis 7")]
    end

    subgraph External
        CHAINS["BTC · ETH · SOL<br/>RPC provider pool"]
        KMS["AWS KMS · Vault ·<br/>offline · HSM/MPC"]
        FEED["Binance<br/>reference prices"]
    end

    WEB --> NGX
    BOT --> NGX
    NGX --> API
    API --> AUTH & TRD & MD & WAL & ADM
    TRD --> MATCH
    MATCH --> OUT
    OUT --> MD
    OUT --> TRD
    TRD --> LEDGER
    WAL --> LEDGER
    WAL --> CHAINS
    WAL --> KMS
    MD --> FEED
    AUTH --> CMP
    ADM --> AUD
    Core --> PG
    API <--> RD
```

### Life of an order

```mermaid
sequenceDiagram
    autonumber
    participant U as Trader
    participant API as API gateway
    participant T as Trading
    participant L as Ledger
    participant M as Matching engine
    participant O as Outbox
    participant WS as WebSocket

    U->>API: POST /api/v1/orders (Idempotency-Key)
    API->>T: validate · risk limits · circuit breaker
    T->>L: reserve funds (balanced postings)
    T->>M: submit (advisory lock per market)
    M->>M: price-time match · self-trade prevention · TIF
    M->>O: executions (same DB transaction)
    O-->>T: settle trade → ledger postings (fail-closed)
    T-->>WS: order update via Redis pub/sub
    WS-->>U: fills and balances, live
```

### Life of a withdrawal

The withdrawal queue is an explicit state machine. Failures and chain reorganisations are states, not exceptions.

```mermaid
stateDiagram-v2
    direction TB
    [*] --> REQUESTED: email confirmed + 2FA + allowlist
    REQUESTED --> VALIDATING
    VALIDATING --> APPROVED: admin approval
    APPROVED --> BUILDING_TRANSACTION
    BUILDING_TRANSACTION --> TRANSACTION_BUILT
    BUILDING_TRANSACTION --> BUILD_FAILED
    TRANSACTION_BUILT --> SIGNING: KMS / Vault / remote
    TRANSACTION_BUILT --> AWAITING_OFFLINE_SIGNATURE: air-gapped
    AWAITING_OFFLINE_SIGNATURE --> SIGNED
    SIGNING --> SIGNED
    SIGNING --> SIGN_FAILED
    SIGNED --> BROADCASTING
    BROADCASTING --> BROADCASTED
    BROADCASTING --> BROADCAST_FAILED
    BROADCASTED --> CONFIRMING
    CONFIRMING --> CONFIRMED
    CONFIRMING --> REORG_DETECTED
    REORG_DETECTED --> CHAIN_REVIEW_REQUIRED
    CONFIRMED --> [*]
```

### Real-time data path

```mermaid
flowchart LR
    B["Binance<br/>combined stream"] --> S["LiveMarketDataService<br/>trade-driven ticker"]
    S --> C["Local cache +<br/>batched Redis writes"]
    C --> F["Batched flush<br/>50 / 100 / 250 ms"]
    F --> W["/ws/markets/stream<br/>drop-oldest queues"]
    W --> M["Shared socket per tab<br/>ref-counted topics"]
    M --> Z["Zustand store<br/>one commit per frame"]
    Z --> UI["Chart · order book · tape"]
```

### Engineering decisions worth noting

| Decision | Why |
|---|---|
| **Modular monolith, not microservices** | Money moves across trading, the ledger and the wallet in one ACID transaction. No distributed sagas are needed, and module boundaries still allow extraction later. |
| **Transactional outbox, no message broker** | Events commit atomically with state changes, so a "dual write" cannot lose an event. Kafka can be added later without changing domain code. |
| **Ledger as the source of truth** | Balances are derived from immutable, balanced postings and never edited in place. Reconciliation and proof of liabilities come from the same data. |
| **Postgres advisory locks per market** | The engine stays deterministic and single-writer per market while running on several replicas. |
| **Fail-closed settlement** | If settlement cannot be proven correct, the trade is not marked settled. |
| **Consensus across RPC providers** | One faulty node cannot credit a deposit. Reorgs and disagreements become operator incidents. |
| **Ports and adapters everywhere** | Custody, email, market data, sanctions screening and SIEM sit behind interfaces, so vendors can be swapped without touching domain logic. |

<p align="right"><a href="#top">↑ back to top</a></p>

## ⚡ Quick start

> [!TIP]
> The quickest look is the **[live demo](https://helium.divyesh.site)**. The quickest local run needs **no Java at all**: see option 2.

### Option 1: the full stack with Docker (recommended)

```bash
git clone https://github.com/D-vyesh/Helium.git
cd Helium
cp .env.example .env          # change the secrets before running anywhere but your laptop
docker compose up --build     # postgres + redis + backend :8080 + frontend :3000 + mailhog
```

| Service | URL |
|---|---|
| Web app | http://localhost:3000 |
| Backend API | http://localhost:8080 |
| API docs (Swagger UI) | http://localhost:8080/swagger-ui/index.html |
| MailHog (dev email inbox) | http://localhost:8025 |

Add the observability stack, **Prometheus** `:9090`, **Grafana** `:3001` and **Jaeger** `:16686`:

```bash
docker compose --profile monitoring up
```

### Option 2: the frontend only, with no Java

This runs the full UI against an in-memory mock API that starts from live prices and fills your resting orders as the price moves.

```bash
npm ci
npm run web:mock              # http://localhost:3100
```

| Sign in with… | You get |
|---|---|
| any email | a normal trader account |
| an email containing `admin` | the admin, treasury and auditor roles |
| an email starting with `mfa` | the two-step verification flow |
| a password containing `wrong` | a failed login |

### Option 3: local development

<details>
<summary><b>Backend</b> (JDK 21)</summary>

```bash
docker compose -f infra/local/compose.yaml up -d   # Postgres + Redis
cd backend/helium-core
./gradlew :app:bootRun        # http://localhost:8080
./gradlew test                # unit + Testcontainers integration tests
./gradlew :app:bootJar        # deployable jar
```

</details>

<details>
<summary><b>Frontend</b> (Node 20.11+, Node 22 recommended)</summary>

```bash
npm ci
npm run web:dev               # http://localhost:3000, needs NEXT_PUBLIC_HELIUM_API_BASE_URL
npm run lint && npm run typecheck && npm test
npm run build
```

See [`apps/web/.env.example`](apps/web/.env.example) for the environment variables.

</details>

<img src="docs/assets/divider.svg" alt="" width="100%" />

## 🔌 API at a glance

The backend exposes **148 REST endpoints across 27 controllers**, documented with OpenAPI at `/swagger-ui/index.html`.

| Area | Base path | Highlights |
|---|---|---|
| Auth | `/api/v1/auth` | register, verify email, login, TOTP, refresh, password reset |
| Markets | `/api/v1/markets` | markets, ticker, order book, trades, candles (`?interval=1m…1M`) |
| Trading | `/api/v1/orders` | place (idempotent), preview, cancel, open orders, order and trade history |
| Wallet | `/api/v1/wallet` | balances, deposit addresses, withdrawals, allowlist |
| API keys | `/api/v1/api-keys` | create, scope, IP-restrict and revoke keys |
| Transparency | `/api/v1/transparency` | proof-of-liabilities Merkle root per asset |
| Admin | `/api/v1/admin/**` | withdrawal approval, governance, custody, blockchain, outbox, audit |

| WebSocket | Auth | Carries |
|---|---|---|
| `/ws/markets/stream` | public | multiplexed tickers, trades, books and candles |
| `/ws/markets/{symbol}/{trades\|orderbook\|ticker\|candles}` | public | single-topic streams |
| `/ws/trading/orders` | user | your order updates and fills |
| `/ws/notifications` | user | account notifications |

<details>
<summary><b>Signing an API-key request</b></summary>

<br/>

Requests made with an API key carry `X-API-Key`, `X-API-Timestamp` (ISO-8601, within 5 minutes), `X-API-Signature`, and optionally `X-API-Nonce` (single use) and `X-API-Body-SHA256`. The signature is a hex HMAC-SHA256 of the canonical request:

```text
METHOD \n PATH \n QUERY \n TIMESTAMP \n BODY_SHA256
```

```bash
KEY='<your API key>'; SECRET='<your API secret>'
TS=$(date -u +%Y-%m-%dT%H:%M:%SZ)
SIG=$(printf 'GET\n/api/v1/wallet/balances\n\n%s\n' "$TS" \
      | openssl dgst -sha256 -hmac "$SECRET" -hex | awk '{print $2}')

curl https://api.example.com/api/v1/wallet/balances \
  -H "X-API-Key: $KEY" -H "X-API-Timestamp: $TS" \
  -H "X-API-Signature: $SIG" -H "X-API-Nonce: $(uuidgen)"
```

</details>

<p align="right"><a href="#top">↑ back to top</a></p>

## 🧪 Quality & testing

Testing is layered, from pure domain logic up to real blockchains.

| Layer | What it covers | Command |
|---|---|---|
| **Domain unit tests** | order book matching, ledger posting rules, order lifecycle invariants, value objects | `./gradlew test` |
| **Integration tests** | every module against **real PostgreSQL and Redis containers** (Testcontainers): settlement, matching, wallet flows, auth, reconciliation, outbox, the API gateway and migrations | `./gradlew test` |
| **Chain certification** | real **bitcoind regtest, Anvil and solana-test-validator**: deposit and withdrawal lifecycles, canonical-chain reorgs and RPC provider disagreement | [`testing/certification`](testing/certification) |
| **Frontend unit tests** | order maths, candle aggregation, indicators, formatters, redirect guards, portfolio valuation, route integrity | `npm test` |
| **Type contracts** | compile-time checks of the API and component contracts | `npm run typecheck` |
| **E2E + accessibility** | Playwright smoke tests of every page at desktop and phone sizes: no script errors, no sideways scroll, **axe WCAG 2.1 A/AA**, and key user flows | `npm run test:e2e` |
| **Load tests** | k6 scenarios for orders, settlements, WebSocket fan-out, failover and replay attacks | [`testing/performance`](testing/performance) |
| **Chaos tests** | backend restart, database restart, Redis down, network partition, outbox failure, Vault outage | [`testing/chaos`](testing/chaos) |

### Continuous integration and delivery

```mermaid
flowchart LR
    PR["PR / push to main"] --> B["Backend<br/>Gradle clean test"]
    PR --> F["Frontend<br/>lint · typecheck · vitest · build"]
    F --> E["E2E<br/>Playwright + axe"]
    PR --> C["Compose validation"]
    B & E & C --> CD["CD: images to GHCR<br/>helium-backend (amd64 + arm64) · helium-frontend"]
```

<img src="docs/assets/divider.svg" alt="" width="100%" />

## ☁️ Infrastructure & operations

### Where it runs today

```mermaid
flowchart LR
    U["Browser"] --> V["Vercel<br/>Next.js frontend"]
    U --> T["Traefik + Let's Encrypt<br/>api.divyesh.site"]
    GH["GitHub Actions"] --> R[("GHCR<br/>images")]
    subgraph AWS["AWS · Terraform · about $33/month"]
        T --> K["k3s on one EC2 instance<br/>backend · Postgres · Redis"]
        K --> S3[("Encrypted S3<br/>backups")]
    end
    R -. pull .-> K
```

The AWS footprint is deliberately lean: no EKS, NAT gateway or load balancer fees, admin access through SSM (SSH is opt-in), and a **$40 monthly budget guard** in Terraform. See the [AWS k3s runbook](docs/runbooks/aws-k3s-deployment.md).

| Target | What's included |
|---|---|
| **Local** | `docker-compose.yml`: the full stack, with an optional monitoring profile |
| **High availability** | `docker-compose.ha.yml`: a Postgres streaming replica, Redis Sentinel, and 3 backend replicas behind nginx |
| **Staging** | `docker-compose.staging.yml` and the [staging runbook](docs/runbooks/staging-deployment.md) |
| **Kubernetes** | [`infra/kubernetes`](infra/kubernetes): a Kustomize base with HPA, PDB, Postgres and Redis StatefulSets and ingress, plus **Argo Rollouts canary** and analysis manifests you can opt into |
| **AWS** | [`infra/aws`](infra/aws): Terraform (VPC, EC2, Elastic IP, IAM for SSM, encrypted S3 backups, budget), k3s bootstrap, Kustomize overlays and a backup CronJob |
| **Backups / DR** | [`infra/production-lite/backup`](infra/production-lite/backup): scheduled backups, **point-in-time recovery** setup, restore, and migration rollback checks |
| **Observability** | Prometheus, Grafana overview and SLO dashboards, an OpenTelemetry Collector and Jaeger tracing |

### Service level objectives (targets)

| SLI | Target |
|---|---|
| Order API success rate | **99.99 %** over 30 days |
| API latency | **P99 < 50 ms** |
| Matching cycle | **P99 < 10 ms** |
| Market data fan-out | **P95 < 20 ms** |
| Trade → ledger settlement | **P95 < 3 s** |
| Outbox processing | **99 % < 500 ms**, backlog < 1000 |

Prometheus alert rules, an [error-budget policy](infra/sre/error-budget-policy.md) and [SRE runbooks](infra/sre/runbooks) are versioned with the code. Full definitions are in [`slo-sli-definitions.md`](infra/sre/slo-sli-definitions.md).

<p align="right"><a href="#top">↑ back to top</a></p>

## 📂 Repository layout

```text
Helium/
├── apps/web/                  Next.js 15 exchange UI (marketing, auth, terminal, wallet, admin)
├── backend/helium-core/
│   ├── app/                   Spring Boot entrypoint, REST/WebSocket gateway, Flyway migrations
│   ├── modules/
│   │   ├── auth-user/         identity, sessions, TOTP, roles, organisations
│   │   ├── trading/           order intake, risk, fees, reservations, settlement
│   │   ├── matching/          order book and matching engine
│   │   ├── market-data/       tickers, candles, trades, book deltas, replay
│   │   ├── ledger/            double-entry ledger, proof of liabilities
│   │   ├── wallet/            HD wallets, chains, custody signing, broadcast
│   │   ├── admin/             reconciliation, governance, treasury, DR
│   │   ├── compliance-lite/   sanctions, AML/KYC, SAR, jurisdiction rules
│   │   ├── audit/             immutable audit log, SIEM port
│   │   └── outbox/            transactional outbox
│   └── shared/                common · security · persistence · observability · test-support
├── infra/                     kubernetes · aws (terraform, k3s) · ha · monitoring · sre · backups
├── testing/                   e2e · performance (k6) · chaos · blockchain certification
└── docs/                      coding standards, module boundaries, runbooks
```

Further reading:
[backend README](backend/helium-core/README.md) ·
[web README](apps/web/README.md) ·
[module dependency rules](docs/module-boundaries/dependency-rules.md) ·
[coding standards](docs/coding-standards) ·
[production release runbook](docs/runbooks/production-release.md) ·
[blockchain certification](docs/runbooks/blockchain-certification.md)

<img src="docs/assets/divider.svg" alt="" width="100%" />

## 🗺️ Roadmap

- [x] Double-entry ledger with reconciliation and a Merkle proof of liabilities
- [x] Matching engine with advanced order types, time in force and self-trade prevention
- [x] Real BTC / ETH / SOL deposits and withdrawals with KMS, Vault, offline and remote signers
- [x] TOTP 2FA, signed API keys, and a withdrawal address allowlist
- [x] Candles at 9 intervals, trade-driven live prices and a multiplexed WebSocket
- [x] Lean AWS deployment with Terraform, k3s and automatic TLS
- [ ] An admin UI for the maker-checker governance queue (the API exists)
- [ ] Scheduled ledger invariant scans and a daily accounting close
- [ ] USDT on ERC-20 and SPL (networks are seeded but disabled)
- [ ] Azure Key Vault and GCP KMS custody signers
- [ ] A light theme
- [ ] Extract matching into a dedicated low-latency service, with an in-memory book and a journal
- [ ] A Kafka adapter for the outbox, for external consumers
- [ ] Multi-region active/passive deployment (`docker-compose.enterprise.yml` is a sketch and does not run yet)

## ❓ FAQ

<details>
<summary><b>Is this a real exchange? Can I deposit money?</b></summary>
<br/>
No. HELIUM is an engineering project and not a licensed financial service. The live demo is for looking around, so please don't send it real funds.
</details>

<details>
<summary><b>Where do the prices on the live demo come from?</b></summary>
<br/>
The tickers, order books, trades and candles you see are live reference data streamed from Binance, so the terminal looks like a real market. Orders you place are matched by HELIUM's own engine and settled in HELIUM's ledger.
</details>

<details>
<summary><b>Why a monolith instead of microservices?</b></summary>
<br/>
A trade touches the order book, the ledger and fees at once. In one process that is a single ACID transaction. Across services it would need sagas and compensation logic, and every extra network hop is a place where money can get out of sync. The module boundaries are kept so that a service can be extracted when there is a real reason to.
</details>

<details>
<summary><b>How does matching stay deterministic with several replicas?</b></summary>
<br/>
Each market is serialised by a Postgres advisory lock, so only one replica matches a given market at a time. Every execution gets a sequence number and a hash of its inputs, so a replay produces identical results.
</details>

<details>
<summary><b>Can I try it without installing Java?</b></summary>
<br/>
Yes. Run <code>npm ci && npm run web:mock</code> and open http://localhost:3100. Any email signs you in.
</details>

## 🤝 Contributing

Contributions, issues and ideas are welcome.

1. Fork the repo and create a branch: `git checkout -b feat/amazing-thing`
2. Follow the [coding standards](docs/coding-standards) and the [module boundaries](docs/module-boundaries/dependency-rules.md)
3. Make sure `./gradlew test`, `npm run lint`, `npm run typecheck`, `npm test` and `npm run test:e2e` all pass
4. Open a pull request with a clear description, and screenshots for UI changes

> [!WARNING]
> HELIUM is **not a licensed financial service**. Do not use it to hold real funds without an independent security audit, regulatory approval, and your own operational controls.

## 📄 License

Distributed under the **MIT License**. See [`LICENSE`](LICENSE) for details.

Charts use [TradingView Lightweight Charts™](https://github.com/tradingview/lightweight-charts). See [`THIRD_PARTY_NOTICES.md`](apps/web/THIRD_PARTY_NOTICES.md).

<img src="docs/assets/divider.svg" alt="" width="100%" />

<div align="center">

**Built by [D-vyesh](https://github.com/D-vyesh)**

If HELIUM taught you something or saved you time, a ⭐ helps others find it.

<sub>HELIUM is named after the element first found in the Sun's spectrum, from its yellow 587.6 nm emission line. That line is the glow in the banner, and the spectrum between each section.</sub>

<br/><br/>

<a href="#top">↑ back to top</a>

</div>
