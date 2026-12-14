<div align="center">

<img src="docs/assets/banner.svg" alt="HELIUM — spot crypto trading with every balance accounted for" width="100%" />

<br />

**A full-stack cryptocurrency exchange built the way real exchanges are built:**<br />
a price-time-priority matching engine, a double-entry ledger as the single source of truth,<br />
multi-chain custody with pluggable KMS signing, and production-grade infrastructure around it.

<br />

[![CI](https://github.com/D-vyesh/Helium/actions/workflows/ci.yml/badge.svg)](https://github.com/D-vyesh/Helium/actions/workflows/ci.yml)
[![CD](https://github.com/D-vyesh/Helium/actions/workflows/cd.yml/badge.svg)](https://github.com/D-vyesh/Helium/actions/workflows/cd.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-f5c542.svg)](LICENSE)

![Java](https://img.shields.io/badge/Java_21-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot_3.5-6DB33F?logo=springboot&logoColor=white)
![Next.js](https://img.shields.io/badge/Next.js_15-000000?logo=nextdotjs&logoColor=white)
![React](https://img.shields.io/badge/React_19-20232A?logo=react&logoColor=61DAFB)
![TypeScript](https://img.shields.io/badge/TypeScript-3178C6?logo=typescript&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL_16-4169E1?logo=postgresql&logoColor=white)
![Redis](https://img.shields.io/badge/Redis_7-DC382D?logo=redis&logoColor=white)
![Kubernetes](https://img.shields.io/badge/Kubernetes-326CE5?logo=kubernetes&logoColor=white)
![Terraform](https://img.shields.io/badge/Terraform-7B42BC?logo=terraform&logoColor=white)

[**Features**](#-features) ·
[**Architecture**](#-architecture) ·
[**Screenshots**](#-screenshots) ·
[**Quick start**](#-quick-start) ·
[**Testing**](#-quality--testing) ·
[**Infrastructure**](#-infrastructure--operations) ·
[**Roadmap**](#-roadmap)

</div>

---

## ✨ At a glance

<table>
<tr>
<td align="center"><b>~64k</b><br/><sub>lines of Java + TypeScript</sub></td>
<td align="center"><b>11</b><br/><sub>bounded-context modules</sub></td>
<td align="center"><b>42</b><br/><sub>versioned Flyway migrations</sub></td>
<td align="center"><b>320+</b><br/><sub>backend tests (unit + Testcontainers)</sub></td>
<td align="center"><b>3</b><br/><sub>blockchains: BTC · ETH · SOL</sub></td>
<td align="center"><b>4</b><br/><sub>custody backends: AWS KMS · Azure KV · Vault · offline</sub></td>
</tr>
</table>

HELIUM is a spot exchange for USDT markets (BTC, ETH, SOL, XRP, DOGE, ADA, LTC, LINK and more). It covers the full product: account opening, two-step sign-in, deposits from the chain, a live trading terminal, settlement into a ledger, withdrawals through an approval and signing pipeline, and the admin and compliance tools needed to run it.

The project focuses on **correctness of money**. Every balance is a ledger posting. Every trade settles atomically. Every withdrawal passes explicit gates. Every privileged action is audited.

---

## 🚀 Features

<details open>
<summary><b>⚡ Trading & Matching Engine</b></summary>

<br />

- **Price-time priority order book**, with sequence-numbered executions and deterministic hashes for every match
- **Order types:** `MARKET`, `LIMIT`, `STOP_LIMIT`, `POST_ONLY`
- **Time in force:** `GTC`, `IOC`, `FOK`, `DAY`, with a scheduler that expires day orders at market close
- **Self-trade prevention:** a taker never fills against its owner's resting orders
- **Order preview:** fee estimates and funds-held calculations before submission
- **Risk controls:** per-user risk limits, a real-time risk surveillance engine, and **market circuit breakers** with halt and resume
- **Fee schedules and maker programs:** tiered maker/taker fees and a market-maker program service
- **Fail-closed settlement:** funds are reserved at order intake, and trades settle through the ledger or not at all
- **Idempotency keys** on order placement, and Postgres advisory locks to serialise each market

</details>

<details open>
<summary><b>📒 Double-Entry Ledger</b> — the financial source of truth</summary>

<br />

- Accounts, balanced posting lines and balance snapshots, enforced by database constraints
- Funds reservation and release, trade settlement, fee accounting, treasury and insurance fund accounting
- **Proof of reserves:** a public transparency endpoint publishes a **Merkle root** of customer balances for each asset
- A ledger invariant scanner, a daily accounting close, and automated plus manual reconciliation against the chain

</details>

<details open>
<summary><b>🔐 Custody & Multi-Chain Wallets</b></summary>

<br />

- **HD wallet** address derivation with network profiles, and QR codes for deposit addresses
- **Bitcoin** (PSBT assembly), **Ethereum** (EIP-1559 with a nonce allocator) and **Solana** (versioned transactions) builders and broadcasters
- **Pluggable custody signing:** AWS KMS, Azure Key Vault, HashiCorp Vault, and an offline cold-wallet flow, all behind one `CustodyProvider` router
- **Hot/cold wallet split**, key rotation, deposit sweeping into treasury accounts
- **RPC provider pool with multi-provider consensus:** observations are cross-checked, reorgs are detected, and consistency incidents are raised for an operator to resolve
- **Deposit lifecycle:** detection → confirmations → credit
- **Withdrawal pipeline:** request → email confirmation → 2FA → address allowlist → admin approval → unsigned transaction → custody signature → broadcast → on-chain observation

</details>

<details open>
<summary><b>🛡️ Security & Identity</b></summary>

<br />

- **Argon2id** password hashing (BCrypt supported for legacy hashes), a password policy, and login throttling with attempt history
- **TOTP two-step verification** with backup codes, email verification and password reset
- JWT access tokens with **rotating refresh tokens**, server-side sessions cached in Redis, and session invalidation broadcast across nodes
- **Signed API keys:** read, trade and withdraw scopes, IP allowlists, HMAC-SHA256 request signing, timestamp windows and single-use nonces to block replays, and 90-day expiry
- Rate limiting, correlation IDs, structured request logs, and secrets that can be rotated through Vault or the environment
- Roles, permissions, organisations and institutional accounts, with **maker-checker governance approvals** for sensitive admin commands

</details>

<details>
<summary><b>📈 Real-Time Market Data</b></summary>

<br />

- Projectors for tickers, candles, public trades and order book snapshots and deltas, all built from sequenced matching events
- **WebSocket streams:** one multiplexed `/ws/markets/stream`, plus authenticated `/ws/trading/orders` and `/ws/notifications`
- Redis pub/sub fan-out, so every backend replica can serve every subscriber
- A replay service that rebuilds projections from the event history

</details>

<details>
<summary><b>🏛️ Compliance, Audit & Operations</b></summary>

<br />

- **Compliance:** sanctions screening when an account registers, a pluggable AML/KYC provider, suspicious-activity reports, a jurisdiction rule engine and regulatory exports
- **Immutable audit log** with a SIEM integration port, and audit search for admins
- **Admin tooling:** reconciliation reports, market listing and halts, emergency system freeze, account freeze, legal holds, treasury management, and disaster-recovery orchestration
- **Notifications and engagement:** a notification centre, price alerts, watchlists, user preferences and an account activity feed
- **Transactional outbox:** events are published reliably with no external broker, with metrics and replay

</details>

<details>
<summary><b>🎨 Web App — the “Spectral Glass” design system</b></summary>

<br />

- Next.js 15 App Router, React 19, TanStack Query 5, Zustand, Radix primitives, React Hook Form + Zod
- **A professional trading terminal:** TradingView lightweight-charts with indicators and timeframes, a live order book, recent trades, and an order ticket with keyboard shortcuts
- Pages for the dashboard, markets, convert, wallet (deposit / withdraw / confirm), open orders and order history, trades, settings (security, API keys, preferences, alerts) and admin reconciliation
- A command palette (`Ctrl K`), a notification tray, and a session gate
- **Accessibility first:** every page passes axe WCAG 2.1 A/AA checks at desktop and phone sizes. The UI respects `prefers-reduced-transparency` and `prefers-contrast`, and its chart palette is checked for colour-vision deficiency
- IBM Plex Sans with tabular figures for every number, self-hosted through `next/font`

</details>

---

## 🏗️ Architecture

HELIUM is a **modular monolith**. It ships as one deployable Spring Boot application, but it is split into bounded-context modules. Each module has its own `domain` / `application` / `infrastructure` layers, and the build enforces the [dependency rules](docs/module-boundaries/dependency-rules.md) between them. You get the operational simplicity of a monolith, and a clear path to extract a service later.

```mermaid
flowchart LR
    subgraph Client
        WEB["Next.js 15 Web App"]
        BOT["API-key Clients / Bots"]
    end

    subgraph Edge
        NGX["nginx / Ingress"]
    end

    subgraph Core["helium-core · Spring Boot 3.5 · Java 21"]
        direction TB
        API["REST + WebSocket Gateway<br/>JWT · Sessions · HMAC API keys · Rate limiting"]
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
        KMS["AWS KMS · Azure KV<br/>HashiCorp Vault"]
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
    participant API as API Gateway
    participant T as Trading
    participant L as Ledger
    participant M as Matching Engine
    participant O as Outbox
    participant MD as Market Data
    participant WS as WebSocket

    U->>API: POST /api/v1/orders (Idempotency-Key)
    API->>T: validate · risk limits · circuit breaker
    T->>L: reserve funds (balanced postings)
    T->>M: submit order (advisory lock per market)
    M->>M: price-time match · self-trade prevention · TIF
    M->>O: executions (same DB transaction)
    O-->>T: settle trade → ledger postings (fail-closed)
    O-->>MD: project ticker · candles · book deltas
    MD-->>WS: fan-out via Redis pub/sub
    WS-->>U: order update + live market data
```

### Engineering decisions worth noting

| Decision | Why |
|---|---|
| **Modular monolith, not microservices** | Money moves across trading, the ledger and the wallet in a single ACID transaction. That removes the need for distributed sagas, and the module boundaries still allow extraction later. |
| **Transactional outbox, no message broker** | Events commit atomically with state changes, so a "dual write" cannot lose an event. Kafka can be added later without changing domain code. |
| **Ledger as the source of truth** | Balances are derived from immutable, balanced postings, never mutated in place. Reconciliation and proof of reserves come from the same data. |
| **Postgres advisory locks per market** | The engine stays deterministic and single-writer per market, while running on several horizontally scaled replicas. |
| **Fail-closed settlement** | If settlement cannot be proven correct, the trade is not marked settled, and an invariant checker raises an alert. |
| **Consensus across RPC providers** | One lying or lagging node cannot credit a deposit. Reorgs and disagreements become operator incidents. |
| **Ports and adapters everywhere** | Custody, email, KMS, sanctions screening and SIEM sit behind interfaces, so vendors can be swapped without touching domain logic. |

---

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

---

## 🧰 Tech stack

| Layer | Technologies |
|---|---|
| **Backend** | Java 21 · Spring Boot 3.5 · Spring Security · Spring Data JPA · Flyway · Micrometer · OpenTelemetry · Gradle (Kotlin DSL) |
| **Frontend** | Next.js 15 (App Router, standalone output) · React 19 · TypeScript · Tailwind CSS · TanStack Query · Zustand · Radix UI · React Hook Form · Zod · lightweight-charts |
| **Data** | PostgreSQL 16 · Redis 7 (sessions, pub/sub fan-out, Sentinel in HA) |
| **Blockchain** | Bitcoin (PSBT) · Ethereum (EIP-1559) · Solana (versioned tx) · bitcoind regtest · Ganache · solana-test-validator |
| **Security** | Argon2id · TOTP · JWT + rotating refresh tokens · HMAC-SHA256 API keys · AWS KMS · Azure Key Vault · GCP KMS · HashiCorp Vault |
| **Infrastructure** | Docker · Docker Compose · Kubernetes + Kustomize · Argo Rollouts (canary) · HPA / PDB · nginx · Terraform (AWS) · k3s |
| **Observability** | Prometheus · Grafana (overview + SLO dashboards) · Jaeger · OpenTelemetry Collector · SLO burn-rate alert rules |
| **Testing** | JUnit 5 · Testcontainers · Vitest · Playwright · axe-core · k6 · chaos scripts |
| **CI/CD** | GitHub Actions → GHCR container images |

---

## ⚡ Quick start

### Option 1: run everything with Docker (recommended)

```bash
git clone https://github.com/D-vyesh/Helium.git
cd Helium
cp .env.example .env          # adjust secrets before anything non-local
docker compose up --build     # postgres + redis + backend :8080 + frontend :3000 + mailhog
```

| Service | URL |
|---|---|
| Web app | http://localhost:3000 |
| Backend API | http://localhost:8080 |
| MailHog (dev email inbox) | http://localhost:8025 |

Add the observability stack: **Prometheus** `:9090`, **Grafana** `:3001`, **Jaeger** `:16686`

```bash
docker compose --profile monitoring up
```

### Option 2: frontend only, with no Java

Start the full UI against an in-memory mock API. **Any email logs in.** An email that contains `admin` unlocks the admin pages.

```bash
npm ci
npm run web:mock              # http://localhost:3100
```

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
<summary><b>Frontend</b> (Node 22)</summary>

```bash
npm ci
npm run web:dev               # http://localhost:3000 — needs NEXT_PUBLIC_HELIUM_API_BASE_URL
npm run lint && npm run typecheck && npm test
npm run build
```

See [`apps/web/.env.example`](apps/web/.env.example) for the environment variables.

</details>

---

## 🧪 Quality & testing

Testing is layered, from pure domain logic to real blockchains under chaos.

| Layer | What it covers | Command |
|---|---|---|
| **Domain unit tests** | Order book matching, the ledger's posting rules, order lifecycle invariants, value objects | `./gradlew test` |
| **Integration tests** | Every module runs against **real PostgreSQL and Redis containers** (Testcontainers): settlement, matching, wallet flows, auth, reconciliation, outbox, the API gateway, and migrations | `./gradlew test` |
| **Frontend unit tests** | Order maths, candle aggregation, indicators, formatters, redirect guards, portfolio valuation, route integrity | `npm test` |
| **Type contracts** | Compile-time checks of the API and component contracts | `npm run typecheck` |
| **E2E + accessibility** | Playwright smoke tests of every page at desktop and phone sizes: no script errors, no sideways scroll, **axe WCAG 2.1 A/AA**, and key user flows | `npm run test:e2e` |
| **Load tests** | k6 scenarios for orders, settlements, WebSocket fan-out, failover and replay attacks | [`testing/performance`](testing/performance) |
| **Chaos tests** | Backend restart, database restart, Redis down, network partition, outbox failure, Vault outage | [`testing/chaos`](testing/chaos) |
| **Chain certification** | A multi-chain compose stack (bitcoind regtest, Ganache, solana-test-validator) with deep-reorg and RPC-failover chaos | [`testing/certification`](testing/certification) |

### Continuous integration

Every pull request and every push to `main` runs:

```mermaid
flowchart LR
    PR["PR / push to main"] --> B["Backend<br/>Gradle clean test"]
    PR --> F["Frontend<br/>lint · typecheck · vitest · build"]
    F --> E["E2E<br/>Playwright + axe"]
    PR --> C["Compose validation"]
    B & E & C --> CD["CD: build and push images to GHCR<br/>helium-backend · helium-frontend"]
```

---

## ☁️ Infrastructure & operations

| Target | What's included |
|---|---|
| **Local** | `docker-compose.yml`: the full stack plus an optional monitoring profile |
| **High availability** | `docker-compose.ha.yml`: a Postgres streaming replica, Redis Sentinel, and 3 backend replicas behind nginx |
| **Staging** | `docker-compose.staging.yml` + [staging runbook](docs/runbooks/staging-deployment.md) |
| **Kubernetes** | [`infra/kubernetes`](infra/kubernetes): Kustomize base, an **Argo Rollouts canary** with an analysis template, HPA, PDB, Postgres and Redis StatefulSets, ingress |
| **AWS** | [`infra/aws`](infra/aws): Terraform (with a budget guard), k3s bootstrap, Kustomize overlays, a backup CronJob, and the [deployment runbook](docs/runbooks/aws-k3s-deployment.md) |
| **Backups / DR** | [`infra/production-lite/backup`](infra/production-lite/backup): scheduled backups, **point-in-time recovery** setup, restore, and migration rollback checks |
| **Observability** | Prometheus, Grafana overview and SLO dashboards, an OTel Collector, Jaeger tracing |

### Service level objectives (targets)

| SLI | Target |
|---|---|
| Order API success rate | **99.99 %** over 30 days |
| API latency | **P99 < 50 ms** |
| Matching cycle | **P99 < 10 ms** |
| Market data fan-out | **P95 < 20 ms** |
| Trade → ledger settlement | **P95 < 3 s** |
| Outbox processing | **99 % < 500 ms**, backlog < 1000 |

Burn-rate alerts, an [error-budget policy](infra/sre/error-budget-policy.md) and [SRE runbooks](infra/sre/runbooks) are versioned with the code. Full definitions: [`slo-sli-definitions.md`](infra/sre/slo-sli-definitions.md).

---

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
│   │   ├── ledger/            double-entry ledger, proof of reserves
│   │   ├── wallet/            HD wallets, chains, custody signing, broadcast
│   │   ├── admin/             reconciliation, governance, treasury, DR
│   │   ├── compliance-lite/   sanctions, AML/KYC, SAR, jurisdiction rules
│   │   ├── audit/             immutable audit log, SIEM port
│   │   └── outbox/            transactional outbox
│   └── shared/                common · security · persistence · observability · test-support
├── infra/                     kubernetes · aws (terraform, k3s) · ha · monitoring · sre · backups
├── testing/                   e2e · performance (k6) · chaos · blockchain certification
├── db/                        reference data, seeds, and rollback notes
└── docs/                      coding standards, module boundaries, runbooks
```

Further reading:
[backend README](backend/helium-core/README.md) ·
[web README](apps/web/README.md) ·
[module dependency rules](docs/module-boundaries/dependency-rules.md) ·
[coding standards](docs/coding-standards) ·
[production release runbook](docs/runbooks/production-release.md) ·
[blockchain certification](docs/runbooks/blockchain-certification.md)

---

## 🗺️ Roadmap

- [x] Double-entry ledger with reconciliation and proof of reserves
- [x] Matching engine with advanced order types, TIF and self-trade prevention
- [x] BTC / ETH / SOL deposits and withdrawals with KMS-backed custody
- [x] TOTP 2FA, signed API keys, and a withdrawal address allowlist
- [x] Kubernetes canary deployments, SLO dashboards and chaos testing
- [ ] Native higher-timeframe candles served by the backend (the UI rolls up 1-minute candles today)
- [ ] An admin governance queue UI for maker-checker approvals
- [ ] Extract matching into a dedicated low-latency service, with an in-memory book and a journal
- [ ] A Kafka adapter for the outbox, for external consumers
- [ ] Multi-region active/passive deployment (`docker-compose.enterprise.yml` is still a sketch and does not run yet)

---

## 🤝 Contributing

Contributions, issues and ideas are welcome.

1. Fork the repo and create a branch: `git checkout -b feat/amazing-thing`
2. Follow the [coding standards](docs/coding-standards) and the [module boundaries](docs/module-boundaries/dependency-rules.md)
3. Make sure `./gradlew test`, `npm run lint`, `npm run typecheck`, `npm test` and `npm run test:e2e` all pass
4. Open a pull request with a clear description, and screenshots for UI changes

> [!WARNING]
> HELIUM is an engineering project and is **not a licensed financial service**. Do not use it to custody real funds without an independent security audit, regulatory approval, and your own operational controls.

---

## 📄 License

Distributed under the **MIT License**. See [`LICENSE`](LICENSE) for details.

Charts use [TradingView Lightweight Charts™](https://github.com/tradingview/lightweight-charts). See [`THIRD_PARTY_NOTICES.md`](apps/web/THIRD_PARTY_NOTICES.md).

---

<div align="center">

**Built by [D-vyesh](https://github.com/D-vyesh)**

If this project helped you or impressed you, please consider giving it a ⭐. It really helps.

<sub>HELIUM is named after the element first discovered in the Sun's spectrum, from its yellow 587.6 nm emission line. That line is the glow in the banner.</sub>

</div>
