# Real Crypto Transactions Setup Runbook

This runbook explains how to configure Helium (`backend/helium-core` and `apps/web`) to generate real deposit addresses, detect on-chain deposits, sweep funds, and execute real signed withdrawals for **BTC**, **ETH**, **USDT (ERC-20)**, and **SOL**.

---

## 1. Why Deposit Address Creation Says "HD Wallet Not Configured"

`POST /api/v1/wallet/addresses` routes to `BitcoinProvider` or `EthereumProvider`, which derive per-user addresses from extended public keys stored in `hd_wallet_chains` (no private keys are ever stored in the Helium database).

**Critical BIP-32/44/84 rule:** `HdAddressGenerator` performs a **single-level** non-hardened derivation (`parentKey / childIndex`). Always supply the **external-chain extended public key ending at `/0`**:
- **BTC Mainnet (P2WPKH `bc1q...`)**: export `xpub` or `zpub` at `m/84'/0'/0'/0`
- **BTC Testnet3 / Regtest (`tb1q...` / `bcrt1q...`)**: export `tpub` or `vpub` at `m/84'/1'/0'/0`
- **ETH & `USDT_ERC20` (`0x...`)**: export `xpub` at `m/44'/60'/0'/0`
- **SOL / `USDT_SPL`**: Solana uses Ed25519 (SLIP-0010 hardened only); import pre-generated public keys into `wallet_deposit_address_pool` via Admin → Custody & Ops → **Import SOL pool** (`POST /api/v1/admin/wallet/address-pool`).

---

## 2. Option A: Local Real-Node Testing (Bitcoin Regtest + Foundry Anvil + Solana Validator)

1. Start the local chain stack (or full certification suite):
   ```powershell
   docker compose -f docker-compose.blockchain-certification.yml up -d postgres redis bitcoin anvil solana
   ```
   Or run the full automated certification suite:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\scripts\certification\run-blockchain-certification.ps1
   ```
2. In `.env`, point RPC nodes at the local containers and enable workers:
   ```dotenv
   HELIUM_BTC_RPC_NODES=http://helium:helium_regtest_password@localhost:18443
   HELIUM_ETH_RPC_NODES=http://localhost:18545
   HELIUM_SOL_RPC_NODES=http://localhost:18899
   HELIUM_WALLET_CHAIN_MONITOR_ENABLED=true
   HELIUM_WALLET_BUILDER_WORKER_ENABLED=true
   HELIUM_CUSTODY_SIGNING_WORKER_ENABLED=true
   HELIUM_WALLET_BROADCAST_WORKER_ENABLED=true
   HELIUM_WALLET_CONFIRMATION_WORKER_ENABLED=true
   ```
3. *(Optional for local/testnet automated signing)* Enable the dev-only HD signer (strictly blocked under `production` and `staging` profiles):
   ```dotenv
   HELIUM_LOCAL_DEV_CUSTODY_ENABLED=true
   HELIUM_LOCAL_DEV_BTC_NETWORK=REGTEST
   HELIUM_LOCAL_DEV_BTC_XPRV=<tprv-or-vprv-at-m/84'/1'/0'/0>
   HELIUM_LOCAL_DEV_ETH_XPRV=<xprv-at-m/44'/60'/0'/0>
   HELIUM_ETH_CUSTODY_ADDRESS=<0x-hot-address>
   ```
4. If using BTC withdrawals on Bitcoin Core, create a watch-only descriptor wallet on `bitcoind`:
   ```bash
   bitcoin-cli -regtest -rpcuser=helium -rpcpassword=helium_regtest_password createwallet "helium-watch" true true "" false true
   ```
   Set `HELIUM_BTC_WATCH_WALLET=helium-watch` (or enter `helium-watch` as the **Watch Wallet** when configuring the BTC HD chain in `/admin`).

---

## 3. Option B: Public Testnets (ETH Sepolia + BTC Testnet3)

1. **RPC Endpoints** in `.env`:
   ```dotenv
   HELIUM_ETH_RPC_NODES=https://eth-sepolia.g.alchemy.com/v2/<YOUR_KEY>
   HELIUM_BTC_RPC_NODES=http://<rpcuser>:<rpcpass>@127.0.0.1:18332
   HELIUM_WALLET_BLOCKCHAIN_CONSENSUS_MINIMUM_HEALTHY_PROVIDERS=1
   HELIUM_WALLET_BLOCKCHAIN_CONSENSUS_MINIMUM_AGREEMENT=1
   ```
2. **Expected Chain IDs** in `/admin` → **Custody & Ops → Blockchain Network Profiles**:
   - `ETH`: `expectedChainId = 11155111` (Sepolia)
   - `BTC`: `expectedChainId = test` (Testnet3)
3. **Configure HD Wallets** in `/admin` → **Custody & Ops → Configure HD wallet**:
   - `ETH`: paste your Sepolia `xpub` (`m/44'/60'/0'/0`)
   - `BTC`: set `BTC Network Profile = TESTNET3`, paste your `tpub` or `vpub` (`m/84'/1'/0'/0`), and set `Watch Wallet` if running Bitcoin Core testnet3.
4. **Custody Signing & Initial Key Bootstrap**:
   - Configure one healthy signing backend in `.env`:
     - **HashiCorp Vault Transit**: `HELIUM_VAULT_ADDRESS`, `HELIUM_VAULT_TOKEN`
     - **AWS KMS**: `HELIUM_AWS_KMS_ENABLED=true`, `HELIUM_AWS_KMS_REGION`
     - **Offline / Hardware PSBT**: `HELIUM_OFFLINE_CUSTODY_RESPONSE_DIRECTORY`
     - **Remote HTTP HSM/MPC Signer**: `HELIUM_REMOTE_CUSTODY_URL`, `HELIUM_REMOTE_CUSTODY_TOKEN`
     - **Local/Testnet Dev Signer** (`local`/`test` profile only): `HELIUM_LOCAL_DEV_CUSTODY_ENABLED=true`
   - Register the initial active key per asset in `/admin` → **Custody & Ops → Bootstrap custody key** (`POST /api/v1/admin/custody/keys/bootstrap`).
5. **Workers**: enable `HELIUM_WALLET_CHAIN_MONITOR_ENABLED`, `HELIUM_WALLET_BUILDER_WORKER_ENABLED`, `HELIUM_CUSTODY_SIGNING_WORKER_ENABLED`, `HELIUM_WALLET_BROADCAST_WORKER_ENABLED`, `HELIUM_WALLET_CONFIRMATION_WORKER_ENABLED`, and optionally `HELIUM_WALLET_SWEEP_ENABLED`.

---

## 4. Option C: Production Mainnet Checklist

`ProductionReadinessValidator` enforces all of the following on startup when `SPRING_PROFILES_ACTIVE=production`:
1. Non-default secrets (`HELIUM_JWT_SECRET`, `HELIUM_TOTP_ENCRYPTION_KEY`, `HELIUM_API_KEY_PEPPER`, `HELIUM_DB_PASSWORD`, `HELIUM_REDIS_PASSWORD`).
2. Transactional email configured (`HELIUM_EMAIL_ENABLED=true`, non-localhost `HELIUM_EMAIL_BASE_URL`, Resend or SMTP).
3. At least **2 independent RPC nodes per chain** (`HELIUM_BTC_RPC_NODES`, `HELIUM_ETH_RPC_NODES`, `HELIUM_SOL_RPC_NODES`) with `HELIUM_WALLET_BLOCKCHAIN_CONSENSUS_MINIMUM_HEALTHY_PROVIDERS >= 2` and `MINIMUM_AGREEMENT >= 2`.
4. `expectedChainId` configured (`1` for ETH/ERC-20, `main` for BTC).
5. `hd_wallet_chains` populated for `BTC` (`MAINNET`) and `ETH`, plus pre-provisioned `wallet_deposit_address_pool` entries for `SOL` / `USDT_SPL`.
6. Production custody active (`HASHICORP_VAULT`, `AWS_KMS`, `OFFLINE`, or `REMOTE_SIGNER`; **`LOCAL_DEV_HD` is strictly rejected**), valid `HELIUM_ETH_CUSTODY_ADDRESS` and `HELIUM_SOL_FEE_PAYER`, and `ACTIVE` rows in `wallet_custody_keys`.
7. Sanctions provider configured (`HELIUM_SANCTIONS_BASE_URL`, `HELIUM_SANCTIONS_API_TOKEN`, `HELIUM_COMPLIANCE_SANCTIONS_REQUIRED=true`).
8. All wallet background workers enabled (`chain-monitor`, `builder`, `signing`, `broadcast`, `confirmation`, `stuck-monitor`).
