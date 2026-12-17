<a id="top"></a>

<div align="center">

<img src="docs/assets/banner.svg" alt="HELIUM — spot crypto trading with every balance accounted for" width="100%" />

<h3>A full-stack cryptocurrency exchange, built the way real exchanges are built.</h3>

<p>
Matching engine · double-entry ledger · Bitcoin, Ethereum and Solana custody · two-factor authentication ·<br/>
real-time WebSocket market data · Kubernetes autoscaling · Terraform on AWS
</p>

<p>
<a href="https://helium.divyesh.site"><img src="https://img.shields.io/badge/▶_Live_demo-helium.divyesh.site-f5c542?style=for-the-badge&labelColor=0c1426" alt="Live demo" /></a>
<a href="#architecture"><img src="https://img.shields.io/badge/Architecture-deep_dive-5aa2ff?style=for-the-badge&labelColor=0c1426" alt="Architecture" /></a>
<a href="#quick-start"><img src="https://img.shields.io/badge/Run_it-locally-34d399?style=for-the-badge&labelColor=0c1426" alt="Run it locally" /></a>
</p>

[![CI](https://github.com/D-vyesh/Helium/actions/workflows/ci.yml/badge.svg)](https://github.com/D-vyesh/Helium/actions/workflows/ci.yml)
[![CD](https://github.com/D-vyesh/Helium/actions/workflows/cd.yml/badge.svg)](https://github.com/D-vyesh/Helium/actions/workflows/cd.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-f5c542.svg)](LICENSE)
![Java 21](https://img.shields.io/badge/Java_21-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot 3.5](https://img.shields.io/badge/Spring_Boot_3.5-6DB33F?logo=springboot&logoColor=white)
![Next.js 15](https://img.shields.io/badge/Next.js_15-000000?logo=nextdotjs&logoColor=white)
![React 19](https://img.shields.io/badge/React_19-20232A?logo=react&logoColor=61DAFB)
![TypeScript](https://img.shields.io/badge/TypeScript-3178C6?logo=typescript&logoColor=white)
![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL_16-4169E1?logo=postgresql&logoColor=white)
![Redis 7](https://img.shields.io/badge/Redis_7-DC382D?logo=redis&logoColor=white)
![Kubernetes](https://img.shields.io/badge/Kubernetes-326CE5?logo=kubernetes&logoColor=white)
![Terraform](https://img.shields.io/badge/Terraform-7B42BC?logo=terraform&logoColor=white)
![AWS](https://img.shields.io/badge/AWS-232F3E?logo=amazonwebservices&logoColor=white)

</div>

<br/>

<details>
<summary><b>Table of contents</b></summary>

<br/>

- [Overview](#overview)
- [Engineering highlights](#engineering-highlights)
- [What's built](#whats-built)
- [Tech stack](#tech-stack)
- [Correctness guarantees](#correctness-guarantees)
- [Architecture](#architecture)
- [Testing & quality](#testing--quality)
- [Infrastructure & deployment](#infrastructure--deployment)
- [Quick start](#quick-start)
- [API overview](#api-overview)
- [Repository layout](#repository-layout)
- [License](#license)

</details>

## Overview

HELIUM is a spot cryptocurrency exchange for **USDT markets** (BTC-USDT, ETH-USDT and SOL-USDT). It covers the whole product: account sign-up with email verification and two-factor authentication, on-chain deposits, a live trading terminal, settlement into a double-entry ledger, withdrawals through an approval and signing pipeline, and the admin, compliance and operations tooling needed to run it.

The project is about **getting money right**. Every balance is derived from ledger postings, every trade settles atomically or not at all, every withdrawal passes explicit security gates, and every privileged action is audited. Around that core sits production infrastructure: horizontal scaling on Kubernetes, infrastructure as code on AWS, CI/CD, and full observability.

## Engineering highlights

- **Matching engine:** designed a price-time-priority order book supporting market, limit, stop-limit and post-only orders with GTC, IOC, FOK and DAY time-in-force, self-trade prevention, and deterministic, sequence-numbered executions.
- **Double-entry ledger:** built the financial source of truth from immutable, balanced postings enforced by PostgreSQL triggers, with fail-closed trade settlement, automated reconciliation and a Merkle-tree proof of liabilities.
- **Multi-chain custody:** implemented Bitcoin (BIP-174 PSBT), Ethereum (EIP-1559) and Solana transaction pipelines with pluggable signers (AWS KMS, HashiCorp Vault, air-gapped offline signing, remote HSM/MPC), multi-provider RPC consensus and chain-reorganisation handling.
- **Security:** two-factor authentication (TOTP) with backup codes, Argon2id password hashing, JWT with rotating refresh tokens, HMAC-SHA256 signed API keys with replay protection, withdrawal address allowlists and maker-checker approvals for sensitive admin actions.
- **Real-time systems:** streamed market data over a multiplexed WebSocket with batched fan-out across replicas through Redis pub/sub, feeding a React trading terminal that commits live updates once per animation frame.
- **Horizontal scaling:** stateless backend replicas autoscaled on Kubernetes by a HorizontalPodAutoscaler on CPU and memory, with PodDisruptionBudgets, Argo Rollouts canary releases, and per-market PostgreSQL advisory locks that keep matching single-writer across replicas.
- **Cloud & DevOps:** GitHub Actions CI/CD publishing multi-architecture Docker images, and Terraform-managed AWS infrastructure running k3s with automatic Let's Encrypt TLS.
- **Quality & observability:** layered testing (JUnit, Testcontainers, blockchain certification on real nodes, Playwright end-to-end and accessibility tests, k6 load tests, chaos experiments) and monitoring with Prometheus, Grafana, OpenTelemetry and Jaeger.

## What's built

### Trading & matching engine

- Price-time-priority order book with sequence-numbered executions and a deterministic SHA-256 hash for every match
- Order types `MARKET`, `LIMIT`, `STOP_LIMIT` and `POST_ONLY`; time in force `GTC`, `IOC`, `FOK` and `DAY`, with a scheduler that expires day orders
- Self-trade prevention, order preview with fee and funds-held estimates, and idempotency keys on order placement
- Funds reserved before an order can match, with fail-closed settlement into the ledger
- Per-user risk limits, a real-time [risk surveillance engine](backend/helium-core/modules/trading/src/main/java/com/helium/core/trading/application/RiskSurveillanceEngine.java) and [market circuit breakers](backend/helium-core/modules/trading/src/main/java/com/helium/core/trading/application/MarketCircuitBreaker.java) with admin halt and resume
- Per-market maker/taker fees, tiered fee schedules and a market-maker program
- One-step **Convert** between assets, executed as a market order through the same engine

### Double-entry ledger & accounting

- Accounts, balanced posting lines and balance snapshots; database triggers reject any update or delete of ledger rows
- Funds reservation and release, trade settlement, fee accounting, treasury and insurance fund accounting
- **Proof of liabilities:** a SHA-256 Merkle root of customer balances per asset, published through a transparency API
- Automated daily reconciliation, plus manual reconciliation against the chain from the admin console

### Wallets & custody

- **HD wallet** address derivation (BIP-32) with network profiles, deposit-address QR codes and a Solana deposit-address pool
- **Bitcoin:** PSBTs built and parsed by a hand-written [BIP-174 implementation](backend/helium-core/modules/wallet/src/main/java/com/helium/core/wallet/application/Bip174Psbt.java), with UTXO locking
- **Ethereum:** EIP-1559 transactions with a leased nonce allocator
- **Solana:** versioned transactions with durable nonces
- **Pluggable signers** behind one [`CustodyProviderRouter`](backend/helium-core/modules/wallet/src/main/java/com/helium/core/wallet/application/CustodyProviderRouter.java) that refuses unhealthy providers:

  | Signer | How it signs |
  |---|---|
  | AWS KMS | KMS `Sign` through the AWS SDK |
  | HashiCorp Vault | Vault Transit signing |
  | Offline (air-gapped) | writes a signing request file and waits for the signed file to come back |
  | Remote signer | a generic HTTP contract for an external HSM or MPC service |
  | Local dev HD | an in-process signer for local and test profiles only, blocked in production |

- Hot/cold wallet split with a sweep policy, key rotation, and deposit sweeping into treasury accounts
- Admin **Custody & Ops setup** screen: HD chains, Solana address pool, custody key bootstrap, network profiles and hot/cold policies
- **RPC provider pool** with circuit breakers, multi-provider consensus, reorg detection, stuck-transaction monitoring and operator incidents
- **Deposit lifecycle:** detection → confirmations → ledger credit
- **Withdrawal pipeline:** request → email confirmation → 2FA → address allowlist → sanctions screening → admin approval → build → custody signature → broadcast → on-chain confirmations, modelled as an explicit [state machine](#life-of-a-withdrawal)

### Authentication & security

- **Two-factor authentication (TOTP)** with backup codes and replay protection
- Email verification, password reset and protection against account pre-hijacking
- **Argon2id** password hashing (BCrypt accepted for legacy hashes), password policy, login throttling and attempt history
- JWT access tokens with **rotating refresh tokens**, server-side sessions cached in Redis, session management, and session invalidation broadcast across nodes
- **Signed API keys** with read, trade and withdraw scopes, IP allowlists, HMAC-SHA256 request signing, single-use nonces and expiry
- User-managed **withdrawal address allowlist** with a cooldown for new addresses and TOTP to change enforcement
- Role-based access control, organisations and institutional accounts, and **maker-checker governance approvals** for sensitive admin commands
- Rate limiting, strict CORS handling, correlation IDs, and a production-readiness validator that refuses to start with unsafe settings

### Real-time market data

- Live reference prices from Binance over one combined WebSocket (book ticker, depth, aggregate trades, mini ticker and klines), with REST refresh and exponential-backoff reconnects
- Trade-driven last price, so a slower ticker frame never overwrites a fresher trade
- Candles for every timeframe from one minute to one month, cached in Redis with one upstream request per symbol and interval
- A single multiplexed stream, `/ws/markets/stream`, with topic subscribe/unsubscribe, snapshots on subscribe, heartbeats, batched flushes and drop-oldest queues so a slow client never stalls the server
- Authenticated order-update and notification streams fanned out across replicas through **Redis pub/sub**
- HELIUM's own projectors for tickers, candles, trades and order-book deltas, built from sequenced matching events, with a replay service

### Admin console & operations

- Withdrawal approval queue, user management, markets and fees
- Custody and RPC health, blockchain incidents and stuck broadcasts
- Reconciliation, audit log search and outbox monitoring
- **Emergency controls:** system freeze, account freeze, market halts and legal holds

### Compliance & audit

- Sanctions screening at registration and on withdrawal
- Pluggable AML/KYC provider, suspicious-activity reports, a jurisdiction rule engine and regulatory exports
- **Immutable audit log** of every privileged action, with a SIEM integration port

### Notifications & engagement

- Transactional email through **Resend or SMTP**, with HTML and plain-text templates for verification, password reset, security alerts, withdrawal confirmation and governance notices
- Notification centre, price alerts, watchlists, user preferences and an account activity feed

### Web application

- Next.js App Router application: landing page, sign-up and sign-in, dashboard, markets, trading terminal, convert, wallet (deposit, withdraw, confirm, allowlist), open orders, order and trade history, settings (security, API keys, preferences, alerts) and admin
- **Trading terminal:** TradingView Lightweight Charts with indicators and every timeframe, live order book, recent trades and an order ticket
- Smooth under load: one shared, reference-counted WebSocket per tab, with live updates committed to the store once per animation frame
- **Keyboard first:** command palette, quick search, side switching and order submission shortcuts
- **Accessible:** pages pass axe WCAG 2.1 A/AA checks at desktop and mobile sizes, and respect reduced-transparency and high-contrast preferences
- Custom "Spectral Glass" design system, a mock-API mode that runs the full UI without the backend, and Vercel Web Analytics

### Scalability & high availability

- **Stateless backend:** sessions, caches and real-time fan-out live in Redis, so any replica can serve any request
- **Kubernetes autoscaling:** a [HorizontalPodAutoscaler](infra/kubernetes/hpa.yaml) scales backend pods on CPU and memory utilisation, with controlled scale-up and scale-down policies
- PodDisruptionBudgets, PostgreSQL and Redis StatefulSets, ingress, and **Argo Rollouts canary releases** with automated analysis
- **Safe on many replicas:** a transaction-scoped PostgreSQL advisory lock per market keeps matching single-writer, and the transactional outbox keeps events consistent
- High-availability Compose stack: PostgreSQL streaming replica, Redis Sentinel and load-balanced backend replicas behind nginx
- Scheduled backups to encrypted S3, point-in-time recovery, restore drills and migration rollback checks

### Cloud, DevOps & observability

- **CI/CD with GitHub Actions:** backend tests, frontend lint, type checks, unit tests, build, end-to-end and accessibility tests, then multi-architecture (amd64 + arm64) Docker images published to GHCR
- **Infrastructure as code with Terraform on AWS:** VPC, EC2, Elastic IP, IAM, encrypted S3 backups and a budget alarm
- k3s Kubernetes with Kustomize overlays, Traefik ingress and automatic **Let's Encrypt TLS**; admin access through AWS SSM with SSH closed
- Frontend deployed on **Vercel**
- **Observability:** Prometheus metrics (Micrometer), Grafana dashboards, OpenTelemetry tracing with Jaeger, structured JSON logs and correlation IDs
- **SRE practice:** SLOs, an error-budget policy, Prometheus alert rules and runbooks, all versioned with the code

<p align="right"><a href="#top">↑ back to top</a></p>

## Tech stack

| Area | Technologies |
|---|---|
| **Languages** | Java 21, TypeScript, SQL, Bash |
| **Backend** | Spring Boot 3.5, Spring Security, Spring Data JPA, Spring JDBC, Spring WebSocket, Spring Mail, Bean Validation, Flyway, springdoc OpenAPI (Swagger UI), Jackson, Gradle |
| **Frontend** | Next.js 15 (App Router), React 19, TanStack Query, Zustand, Radix UI, Tailwind CSS, React Hook Form, Zod, TradingView Lightweight Charts |
| **Data** | PostgreSQL 16, Redis 7 (cache, sessions, pub/sub) |
| **Blockchain & cryptography** | bitcoinj, web3j, Bouncy Castle, BIP-32, BIP-174 (PSBT), EIP-1559, Solana versioned transactions, Argon2id, HMAC-SHA256, TOTP, Merkle trees |
| **Key management** | AWS KMS, HashiCorp Vault (Transit), offline air-gapped signing, remote HSM/MPC signer |
| **Cloud & DevOps** | AWS (EC2, VPC, IAM, S3, KMS, SSM), Terraform, Kubernetes, k3s, Kustomize, Argo Rollouts, Docker, Docker Compose, GitHub Actions, GHCR, Traefik, nginx, Let's Encrypt, Vercel |
| **Observability** | Prometheus, Grafana, OpenTelemetry, Jaeger, Micrometer, Logstash JSON logging |
| **Testing** | JUnit 5, Testcontainers, Spring Boot Test, Vitest, Playwright, axe-core, k6, chaos testing |
| **Architecture & patterns** | Modular monolith, domain-driven design (bounded contexts), hexagonal architecture (ports & adapters), transactional outbox, event-driven projections, REST, WebSocket, idempotency, optimistic and advisory locking |

## Correctness guarantees

Each rule below is enforced in code, and the table links to where.

| # | Guarantee | Enforced by |
|:-:|---|---|
| 1 | **Every ledger transaction balances.** Debits equal credits for every asset, or the transaction is rejected. | [`LedgerTransaction`](backend/helium-core/modules/ledger/src/main/java/com/helium/core/ledger/domain/LedgerTransaction.java) |
| 2 | **The ledger is append-only.** Postgres triggers reject any `UPDATE` or `DELETE` on transactions, posting lines and idempotency records. | [`V1__ledger_foundation.sql`](backend/helium-core/app/src/main/resources/db/migration/V1__ledger_foundation.sql) |
| 3 | **Funds are reserved before an order can match**, and a trade settles through the ledger or is not marked settled (fail-closed). | `trading` module · [`OrderLifecycleInvariantChecker`](backend/helium-core/modules/trading/src/main/java/com/helium/core/trading/application/OrderLifecycleInvariantChecker.java) |
| 4 | **Each market has exactly one writer**, even with many replicas: matching runs under a transaction-scoped Postgres advisory lock per market. | [`SubmitOrderService`](backend/helium-core/modules/matching/src/main/java/com/helium/core/matching/application/SubmitOrderService.java) |
| 5 | **Matching is reproducible.** Every execution gets a per-market sequence number and a deterministic, length-prefixed SHA-256 hash. | [`MatchingSequenceService`](backend/helium-core/modules/matching/src/main/java/com/helium/core/matching/application/MatchingSequenceService.java) · [`MatchingHash`](backend/helium-core/modules/matching/src/main/java/com/helium/core/matching/application/MatchingHash.java) |
| 6 | **One lying or lagging node cannot credit a deposit.** Observations are cross-checked across an RPC provider pool, and reorgs become operator incidents. | [`BlockchainObservationConsensusService`](backend/helium-core/modules/wallet/src/main/java/com/helium/core/wallet/application/BlockchainObservationConsensusService.java) · [`CanonicalChainReorgIntegrationTest`](backend/helium-core/app/src/test/java/com/helium/core/wallet/certification/CanonicalChainReorgIntegrationTest.java) |
| 7 | **No double-spends from our own wallets.** Ethereum nonces are leased with a TTL, and Bitcoin UTXOs are locked while a withdrawal uses them. | [`EthereumNonceAllocator`](backend/helium-core/modules/wallet/src/main/java/com/helium/core/wallet/application/EthereumNonceAllocator.java) · [`BtcUtxoLock`](backend/helium-core/modules/wallet/src/main/java/com/helium/core/wallet/domain/BtcUtxoLock.java) |
| 8 | **Signed API requests cannot be replayed.** HMAC-SHA256 over the canonical request, a short timestamp window, and single-use nonces. | [`ApiKeyAuthenticationFilter`](backend/helium-core/app/src/main/java/com/helium/core/app/api/ApiKeyAuthenticationFilter.java) · [`ApiKeyNonceService`](backend/helium-core/app/src/main/java/com/helium/core/app/api/ApiKeyNonceService.java) |
| 9 | **Events are never lost.** Domain events commit in the same database transaction as the state change that caused them, through a transactional outbox. | [`OutboxPublisher`](backend/helium-core/modules/outbox/src/main/java/com/helium/core/outbox/application/OutboxPublisher.java) |

<p align="right"><a href="#top">↑ back to top</a></p>

## Architecture

HELIUM is a **modular monolith**: one deployable Spring Boot application split into bounded-context modules. Each module has its own `domain`, `application` and `infrastructure` layers, and Gradle project dependencies enforce the [dependency rules](docs/module-boundaries/dependency-rules.md) between them. It keeps the operational simplicity of a monolith with a clear path to extract a service later.

```mermaid
flowchart LR
    subgraph Client
        WEB["Next.js web app"]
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
    C --> F["Batched flush"]
    F --> W["/ws/markets/stream<br/>drop-oldest queues"]
    W --> M["Shared socket per tab<br/>ref-counted topics"]
    M --> Z["Zustand store<br/>one commit per frame"]
    Z --> UI["Chart · order book · tape"]
```

### Key engineering decisions

| Decision | Why |
|---|---|
| **Modular monolith, not microservices** | A trade touches the order book, the ledger and fees at once. In one process that is a single ACID transaction; across services it would need sagas and compensation logic. Module boundaries still allow extraction later. |
| **Transactional outbox, no message broker** | Events commit atomically with state changes, so a "dual write" cannot lose an event. A Kafka adapter can be added without changing domain code. |
| **Ledger as the source of truth** | Balances are derived from immutable, balanced postings and never edited in place. Reconciliation and proof of liabilities come from the same data. |
| **Postgres advisory locks per market** | Only one replica matches a given market at a time, and every execution carries a sequence number and input hash, so the engine stays deterministic and replayable while the backend scales horizontally. |
| **Stateless replicas + Redis** | Sessions, caches and WebSocket fan-out live in Redis, so the autoscaler can add or remove pods without sticky sessions. |
| **Fail-closed settlement** | If settlement cannot be proven correct, the trade is not marked settled. |
| **Consensus across RPC providers** | One faulty node cannot credit a deposit. Reorgs and disagreements become operator incidents. |
| **Ports and adapters everywhere** | Custody, email, market data, sanctions screening and SIEM sit behind interfaces, so vendors can be swapped without touching domain logic. |

<p align="right"><a href="#top">↑ back to top</a></p>

## Testing & quality

Testing is layered, from pure domain logic up to real blockchains.

| Layer | What it covers | Command |
|---|---|---|
| **Domain unit tests** | order book matching, ledger posting rules, order lifecycle invariants, value objects | `./gradlew test` |
| **Integration tests** | every module against **real PostgreSQL and Redis containers** (Testcontainers): settlement, matching, wallet flows, auth, reconciliation, outbox, the API gateway and migrations | `./gradlew test` |
| **Chain certification** | real **bitcoind regtest, Anvil and solana-test-validator**: deposit and withdrawal lifecycles, canonical-chain reorgs and RPC provider disagreement | [`testing/certification`](testing/certification) |
| **Frontend unit tests** | order maths, candle aggregation, indicators, formatters, redirect guards, portfolio valuation, route integrity | `npm test` |
| **Type contracts** | compile-time checks of the API and component contracts | `npm run typecheck` |
| **E2E + accessibility** | Playwright smoke tests of every page at desktop and mobile sizes: no script errors, no horizontal scroll, **axe WCAG 2.1 A/AA**, and key user flows | `npm run test:e2e` |
| **Load tests** | k6 scenarios for orders, settlements, WebSocket fan-out, failover and replay attacks | [`testing/performance`](testing/performance) |
| **Chaos tests** | backend restart, database restart, Redis outage, network partition, outbox failure, Vault outage | [`testing/chaos`](testing/chaos) |

### Continuous integration and delivery

```mermaid
flowchart LR
    PR["PR / push to main"] --> B["Backend<br/>Gradle clean test"]
    PR --> F["Frontend<br/>lint · typecheck · vitest · build"]
    F --> E["E2E<br/>Playwright + axe"]
    PR --> C["Compose validation"]
    B & E & C --> CD["CD: images to GHCR<br/>helium-backend (amd64 + arm64) · helium-frontend"]
```

## Infrastructure & deployment

### Production setup

```mermaid
flowchart LR
    U["Browser"] --> V["Vercel<br/>Next.js frontend"]
    U --> T["Traefik + Let's Encrypt<br/>api.divyesh.site"]
    GH["GitHub Actions"] --> R[("GHCR<br/>images")]
    subgraph AWS["AWS · provisioned with Terraform"]
        T --> K["k3s Kubernetes<br/>backend · Postgres · Redis"]
        K --> S3[("Encrypted S3<br/>backups")]
    end
    R -. pull .-> K
```

The AWS environment is cost-optimised: a single-node k3s cluster instead of a managed control plane, no NAT gateway or load balancer, admin access through SSM, and a budget alarm managed in Terraform. See the [AWS k3s runbook](docs/runbooks/aws-k3s-deployment.md).

| Target | What's included |
|---|---|
| **Local** | `docker-compose.yml`: the full stack, with an optional monitoring profile |
| **High availability** | `docker-compose.ha.yml`: a Postgres streaming replica, Redis Sentinel and multiple backend replicas behind nginx |
| **Staging** | `docker-compose.staging.yml` and the [staging runbook](docs/runbooks/staging-deployment.md) |
| **Kubernetes** | [`infra/kubernetes`](infra/kubernetes): Kustomize base with HorizontalPodAutoscaler, PodDisruptionBudget, Postgres and Redis StatefulSets, ingress, and Argo Rollouts canary with analysis |
| **AWS** | [`infra/aws`](infra/aws): Terraform (VPC, EC2, Elastic IP, IAM for SSM, encrypted S3 backups, budget alarm), k3s bootstrap, Kustomize overlays and a backup CronJob |
| **Backups / DR** | [`infra/production-lite/backup`](infra/production-lite/backup): scheduled backups, point-in-time recovery, restore and migration rollback checks |
| **Observability** | Prometheus, Grafana overview and SLO dashboards, an OpenTelemetry Collector and Jaeger tracing |

SLO definitions, the [error-budget policy](infra/sre/error-budget-policy.md), Prometheus alert rules and [SRE runbooks](infra/sre/runbooks) are versioned with the code in [`infra/sre`](infra/sre).

<p align="right"><a href="#top">↑ back to top</a></p>

## Quick start

The quickest look is the **[live demo](https://helium.divyesh.site)**.

### Option 1: full stack with Docker

```bash
git clone https://github.com/D-vyesh/Helium.git
cd Helium
cp .env.example .env          # change the secrets before running anywhere but your laptop
docker compose up --build     # postgres + redis + backend + frontend + mailhog
```

| Service | URL |
|---|---|
| Web app | http://localhost:3000 |
| Backend API | http://localhost:8080 |
| API docs (Swagger UI) | http://localhost:8080/swagger-ui/index.html |
| MailHog (dev email inbox) | http://localhost:8025 |

Add Prometheus, Grafana and Jaeger with `docker compose --profile monitoring up`.

### Option 2: frontend only, no Java needed

Runs the full UI against an in-memory mock API that starts from live prices and fills resting orders as the price moves.

```bash
npm ci
npm run web:mock              # http://localhost:3100
```

| Sign in with… | You get |
|---|---|
| any email | a trader account |
| an email containing `admin` | the admin, treasury and auditor roles |
| an email starting with `mfa` | the two-factor authentication flow |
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

## API overview

REST endpoints are documented with OpenAPI at `/swagger-ui/index.html`.

| Area | Base path | Highlights |
|---|---|---|
| Auth | `/api/v1/auth`, `/api/v1/sessions` | register, verify email, login, TOTP 2FA, refresh, password reset, session management |
| Markets | `/api/v1/markets` | markets, ticker, order book, trades, candles (`?interval=1m…1M`) |
| Trading | `/api/v1/orders` | place (idempotent), preview, cancel, open orders, order and trade history |
| Wallet | `/api/v1/wallet` | balances, deposit addresses, withdrawals, allowlist |
| API keys | `/api/v1/api-keys` | create, scope, IP-restrict and revoke keys |
| Account | `/api/v1/notifications`, `/api/v1/price-alerts`, `/api/v1/preferences` | notifications, price alerts, preferences, watchlist |
| Transparency | `/api/v1/transparency` | proof-of-liabilities Merkle root per asset |
| Admin | `/api/v1/admin/**` | withdrawal approval, governance, custody, blockchain, outbox, audit, emergency controls |

| WebSocket | Auth | Carries |
|---|---|---|
| `/ws/markets/stream` | public | multiplexed tickers, trades, order books and candles |
| `/ws/markets/{symbol}/{trades\|orderbook\|ticker\|candles}` | public | single-topic streams |
| `/ws/trading/orders` | user | order updates and fills |
| `/ws/notifications` | user | account notifications |

<details>
<summary><b>Signing an API-key request</b></summary>

<br/>

Requests made with an API key carry `X-API-Key`, `X-API-Timestamp` (ISO-8601), `X-API-Signature`, and optionally `X-API-Nonce` (single use) and `X-API-Body-SHA256`. The signature is a hex HMAC-SHA256 of the canonical request:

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

## Repository layout

```text
Helium/
├── apps/web/                  Next.js exchange UI (marketing, auth, terminal, wallet, admin)
├── backend/helium-core/
│   ├── app/                   Spring Boot entrypoint, REST/WebSocket gateway, Flyway migrations
│   ├── modules/
│   │   ├── auth-user/         identity, sessions, TOTP 2FA, roles, organisations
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

## License

Distributed under the **MIT License**. See [`LICENSE`](LICENSE) for details.

Charts use [TradingView Lightweight Charts™](https://github.com/tradingview/lightweight-charts). See [`THIRD_PARTY_NOTICES.md`](apps/web/THIRD_PARTY_NOTICES.md).

HELIUM is an engineering project and is not operated as a licensed financial service.

<div align="center">

<br/>

**Built by [D-vyesh](https://github.com/D-vyesh)**

<a href="#top">↑ back to top</a>

</div>
