# Real Crypto Transactions: Setup Runbook (Ethereum Sepolia: ETH + USDT)

This runbook turns on real on-chain deposits and withdrawals in Helium, step by step: every site, button and field.
It targets the **Ethereum Sepolia testnet** first (free coins, no real money), with **ETH** and a test **USDT (ERC-20)** token,
running on the AWS k3s server (`api.divyesh.site`). Section 11 lists what changes for mainnet.

Time needed: about 1.5 hours. Cost: about $1 a month for the KMS key (plus $0.15 per 10,000 signatures); the rest is free.

---

## 0. Where things stand, and the limits of this setup

**Before this runbook, Helium cannot make real transactions.** The wallet code exists (deposit address derivation, chain
monitor, withdrawal builder, signing, broadcast, confirmations, admin screens), but on the server every wallet worker is
off, no blockchain node is configured, and there is no signing key, xpub or custody key.

What you will have after this runbook:

| Works | Does not work (yet) |
|---|---|
| Each user gets their own Sepolia ETH / USDT deposit address | Automatic sweeps of deposits into the hot wallet (you move them by hand, section 9) |
| Deposits are detected, confirmed and credited to the user's balance | BTC, SOL and USDT on Solana (see the appendix) |
| Withdrawals: user confirms by email + authenticator code, an admin approves, AWS KMS signs, Helium broadcasts and tracks confirmations | Mainnet (section 11) |

Why it is built this way (limits found in the code):

1. **AWS KMS signs only with its one key.** Withdrawals all leave from one hot-wallet address, so KMS is a good fit for them.
   But user deposits sit on many per-user addresses, and the auto-sweep asks the signer for keys named
   `<hot key>/deposit/<n>`, which do not exist in KMS. So auto-sweep stays **off**, and you sweep by hand with MetaMask.
2. **HashiCorp Vault Transit has no secp256k1 keys**, so Vault cannot sign for ETH or BTC (the older version of this runbook
   said it could). Vault only suits Solana (Ed25519).
3. **BTC with KMS would build invalid transactions.** BTC withdrawals spend coins sitting on user deposit addresses, and KMS
   would sign every input with the hot key. BTC needs the offline or remote PSBT signer and your own Bitcoin Core node.
4. **The sanctions-screening hook expects Helium's own API** (`POST /v1/screening/addresses`); no vendor offers that directly.
   It is optional on testnet and required on mainnet (section 11).

Your seed phrase never goes onto the server. Helium only stores the **public** key (xpub) to derive deposit addresses;
the hot wallet's private key lives inside AWS KMS and never leaves it.

---

## 1. Create the deposit seed phrase and its xpub (offline)

The seed phrase controls every user deposit address. Treat it like cash.

1. In a browser, open **https://github.com/iancoleman/bip39/releases**. Under the latest release, click **Assets** →
   **bip39-standalone.html** to download it.
2. Turn off Wi-Fi / unplug the network cable, then double-click `bip39-standalone.html` to open it.
3. At the top:
   - **Generate a random mnemonic**: choose **24** words in the dropdown, then click **Generate**.
   - **Coin**: choose **ETH - Ethereum**.
4. Write the 24 words in the **BIP39 Mnemonic** box on paper. Two copies, stored apart. Never type them into a website,
   chat, email, cloud note or the server.
5. Scroll to **Derivation Path** and click the **BIP44** tab. Leave **Account** = `0` and **External / Internal** = `0`.
   The box **BIP32 Derivation Path** must read `m/44'/60'/0'/0`.
6. Copy the value in **BIP32 Extended Public Key** (it starts with `xpub`). Paste it into a text file; you need it in
   step 7. (The xpub is public: it can show addresses and balances but cannot spend.)
7. Scroll to **Derived Addresses** and note the address at path `m/44'/60'/0'/0/0`.
8. Close the tab, then turn the network back on.

Check (recommended): in a **separate browser profile** with MetaMask, choose **Import an existing wallet** and enter the 24
words. MetaMask's **Account 1** must equal the address from step 7. This MetaMask is your "deposit sweeper" (section 9);
use it only for that.

---

## 2. Get RPC endpoints (how Helium talks to Ethereum)

### 2a. Alchemy (required)
1. Go to **https://dashboard.alchemy.com** and sign up (Google login works).
2. Click **Create new app** (or **+ Create App**).
   - **Name**: `helium-sepolia`
   - **Chain**: **Ethereum**; **Network**: **Ethereum Sepolia**.
   - Click **Create app**.
3. On the app page, click **API Key** (or **Endpoints**). Copy the **HTTPS** URL. It looks like
   `https://eth-sepolia.g.alchemy.com/v2/AbC123...`.
4. Recommended: open the app's **Settings** (or **Security**) → **Allowlist** → **IP addresses** → add `15.135.10.25`
   (the server) → **Save**. Then a leaked key is useless anywhere else.

### 2b. Infura (optional second node)
1. Go to **https://developer.metamask.io** (Infura) and sign up.
2. Open your **API key** (one is created for you), click **Endpoints** / **Active Endpoints**, and tick **Ethereum** → **Sepolia**.
3. Copy the HTTPS URL: `https://sepolia.infura.io/v3/<key>`.

### 2c. Put them in `.env`
In the repo root, create `.env` if it does not exist (it is git-ignored; never commit it) and add one line, comma-separated,
no spaces:

```dotenv
HELIUM_ETH_RPC_NODES=https://eth-sepolia.g.alchemy.com/v2/<alchemy-key>,https://sepolia.infura.io/v3/<infura-key>
```

---

## 3. Create the hot wallet in AWS KMS

The hot wallet is the address withdrawals are paid from. Its key is created inside AWS KMS and can only be *used*, never
read out, by the server.

### 3a. Create the key with Terraform (recommended)

> **Important:** always run `apply` with the three `-target` flags below. A plain `terraform apply` in this folder also
> wants to change the running server (a newer Ubuntu image was guarded against, but a changed startup script and admin
> firewall rules still show as differences). `-target` touches only the KMS key, its alias and its permission.

```powershell
terraform -chdir=infra/aws/terraform plan -var enable_kms_custody=true -target=aws_kms_key.eth_hot -target=aws_kms_alias.eth_hot -target=aws_iam_role_policy.kms_custody
```

Check the plan says **3 to add, 0 to change, 0 to destroy**, then run:

```powershell
terraform -chdir=infra/aws/terraform apply -var enable_kms_custody=true -target=aws_kms_key.eth_hot -target=aws_kms_alias.eth_hot -target=aws_iam_role_policy.kms_custody
```

Type `yes` when asked.

### 3b. Or create it in the AWS Console (same result)
1. Sign in at **https://console.aws.amazon.com**, set the region (top right) to **Asia Pacific (Sydney) ap-southeast-2**.
2. Search **KMS** → **Customer managed keys** → **Create key**.
   - **Key type**: **Asymmetric**. **Key usage**: **Sign and verify**. **Key spec**: **ECC_SECG_P256K1**. → **Next**.
   - **Alias**: `helium-eth-hot`. → **Next**.
   - **Key administrators**: your own IAM user. → **Next**.
   - **Key users**: tick the role **helium-staging-k3s-role**. → **Next** → **Finish**.
3. Search **IAM** → **Roles** → **helium-staging-k3s-role** → **Add permissions** → **Create inline policy** → **JSON**, paste
   (replace the ARN with your key's ARN from the KMS page):

   ```json
   {
     "Version": "2012-10-17",
     "Statement": [{
       "Effect": "Allow",
       "Action": ["kms:Sign", "kms:GetPublicKey", "kms:DescribeKey"],
       "Resource": "arn:aws:kms:ap-southeast-2:<account-id>:key/<key-id>"
     }]
   }
   ```
   → **Next** → name `helium-staging-kms-custody` → **Create policy**.

### 3c. Get the hot wallet's address

```powershell
npm install
```

```powershell
node scripts/custody/kms-eth-address.mjs --key alias/helium-eth-hot --region ap-southeast-2
```

It prints:

```
ETH address:            0xAbC...   <- the hot wallet address
Compressed public key:  02ab...    <- needed in step 7b
```

Add the address to `.env`:

```dotenv
HELIUM_ETH_CUSTODY_ADDRESS=0xAbC...
```

Keep the compressed public key for step 7b.

---

## 4. Create a test USDT token (Sepolia has no official USDT)

1. Make sure your **sweeper MetaMask** (section 1) is on **Sepolia**: click the network menu (top left) → turn on
   **Show test networks** → choose **Sepolia**. It needs a little Sepolia ETH for gas first: do step 5 for the MetaMask
   Account 1 address too.
2. Open **https://remix.ethereum.org**.
3. In **File explorer**, click the **Create new file** icon and name it `TestUSDT.sol`. Paste:

   ```solidity
   // SPDX-License-Identifier: MIT
   pragma solidity ^0.8.20;

   import "@openzeppelin/contracts/token/ERC20/ERC20.sol";
   import "@openzeppelin/contracts/access/Ownable.sol";

   contract TestUSDT is ERC20, Ownable {
       constructor() ERC20("Test Tether USD", "USDT") Ownable(msg.sender) {}

       function decimals() public pure override returns (uint8) {
           return 6;
       }

       function mint(address to, uint256 amount) external onlyOwner {
           _mint(to, amount);
       }
   }
   ```
4. Left bar → **Solidity compiler** icon → **Compiler** `0.8.20` or newer → **Compile TestUSDT.sol**.
5. Left bar → **Deploy & run transactions** icon:
   - **Environment**: **Injected Provider - MetaMask**. Approve the connection in MetaMask.
   - **Contract**: **TestUSDT**. Click **Deploy** and confirm in MetaMask.
6. Under **Deployed Contracts**, click the copy icon next to **TESTUSDT AT 0x...**. This is the **token contract address**
   (step 7c).
7. Expand the deployed contract → **mint**: `to` = the hot wallet address from step 3c, `amount` = `1000000000` (1,000 USDT,
   because of 6 decimals) → **transact** → confirm in MetaMask. Mint some to MetaMask Account 1 too, for deposit tests.

---

## 5. Fund the hot wallet with test ETH (for gas and ETH withdrawals)

1. Open **https://cloud.google.com/application/web3/faucet/ethereum/sepolia** and sign in with Google.
2. **Network**: **Ethereum Sepolia**. Paste the hot wallet address from step 3c → **Receive 0.05 Sepolia ETH**.
3. Check it arrived: **https://sepolia.etherscan.io** → paste the address in the search bar.

Other faucets if that one is dry: Alchemy's faucet (needs a small mainnet balance) or **https://sepolia-faucet.pk910.de** (mining faucet).

---

## 6. Apply the config to the server

`infra/aws/k8s/configmap-patch.yaml` already has the wallet workers turned on, AWS KMS on, and sweep off.
`set-crypto-config.ps1` copies those flags, plus the two `.env` values, onto the server through AWS SSM and restarts the
backend (same image tag; it does not upgrade).

1. Preview (sends nothing):

   ```powershell
   powershell -ExecutionPolicy Bypass -File .\infra\aws\set-crypto-config.ps1 -DryRun
   ```
2. Apply:

   ```powershell
   powershell -ExecutionPolicy Bypass -File .\infra\aws\set-crypto-config.ps1
   ```

   It ends with `successfully rolled out` and `Wallet config applied.`

Note: SSM keeps the command text in its history, which includes the RPC URL in base64. Only people with SSM access to your
AWS account can see it; the Alchemy IP allowlist (step 2a) makes the key useless elsewhere anyway.

---

## 7. Set up the wallet in Helium admin

Sign in at **https://helium.divyesh.site** with an admin account and open **https://helium.divyesh.site/admin** →
tab **Custody & Ops**.

First check the card **Custody Signing Backends**: **AWS_KMS** must show **Healthy**. If it shows **Unconfigured**,
step 6 did not apply; see section 10.

### 7a. Deposit addresses (HD wallet)
1. In the card **HD Wallets & Deposit Address Derivation**, click **Configure HD wallet**.
2. **Network**: **ETH (and USDT_ERC20)**.
3. **Derivation Path**: `m/44'/60'/0'/0` (already filled in).
4. **Extended Public Key (xpub)**: paste the `xpub...` from step 1.6. (Never an xprv or the words.)
5. Click **Save HD Wallet**. The table now shows **ETH** with Next Index `0`.

### 7b. Hot-wallet signing key
1. In **Custody Signing Backends**, click **Bootstrap custody key**.
2. Fill in:
   - **Asset**: **ETH** (USDT uses the ETH key automatically)
   - **Provider**: **AWS_KMS**
   - **Algorithm**: **SECP256K1_ECDSA**
   - **Key Version**: `v1`
   - **Key Alias**: `alias/helium-eth-hot`
   - **Public Key Hex**: the compressed public key from step 3c
3. Click **Register Key**. The **Custody Keys** table shows the ETH key as **ACTIVE**.

### 7c. Network profiles
In **Blockchain Network Profiles**, click **Edit** on each row:

| Network | Expected Chain ID | Token Contract / Mint | Decimals | Explorer Tx URL Template | Deposits | Withdrawals | Auto-sweep |
|---|---|---|---|---|---|---|---|
| **ETH** | `11155111` | – | – | `https://sepolia.etherscan.io/tx/{txHash}` | On | On | **Off** |
| **USDT_ERC20** | `11155111` | address from step 4.6 | `6` | `https://sepolia.etherscan.io/tx/{txHash}` | On | On | **Off** |
| **BTC** | – | – | – | – | **Off** | **Off** | Off |
| **SOL** | – | – | – | – | **Off** | **Off** | Off |
| **USDT_SPL** | – | – | – | – | **Off** | **Off** | Off |

Set **Withdrawal Fee** to what users pay per withdrawal (for example `0.001` for ETH, `1` for USDT) and leave
**Min Sweep Amount** at `0`. Click **Save Network** each time.

Leave **Hot & Cold Sweep Policies** empty.

---

## 8. Test end to end

Use a normal (non-admin) test account.

**Turn on two-step verification first:** withdrawals need an authenticator code. **Settings** → **Two-step verification** → scan
the QR code with Google Authenticator / Authy → enter the code.

### 8a. Deposit
1. Open **Wallet** and click **Deposit** on the ETH row (or go straight to `https://helium.divyesh.site/wallet/deposit`).
2. **Asset to deposit**: **ETH**; **Network**: **ETH**. Click **Create ETH address** and copy it.
3. In MetaMask (any Sepolia account), **Send** `0.01` SepoliaETH to that address.
4. The deposit appears under **History** → **Deposits** as pending, counts confirmations, then becomes credited; your **Available**
   balance goes up.
5. Repeat with **USDT** / **USDT_ERC20**. In MetaMask, import the token first (**Import tokens** → paste the contract
   address) and send e.g. `50` USDT.

### 8b. Withdrawal
1. Open **Wallet** and click **Withdraw** on the ETH row (or `https://helium.divyesh.site/wallet/withdraw`).
2. **Asset to withdraw**: **ETH**; **Withdrawal network**: **ETH**; **Destination address**: a MetaMask address;
   **Amount**: `0.005`. Click **Withdraw ETH**.
3. Open the email "confirm your withdrawal" → click the link → **Yes, this was me** → enter the 6-digit authenticator code →
   **Release withdrawal**.
4. As admin: **/admin** → tab **Withdrawals** → find it → **Approve** → **Approve withdrawal**.
5. Within about a minute the backend builds, signs (KMS) and broadcasts. Watch **Custody & Ops** (signatures and broadcast
   tables) and the user's **History**. Click the transaction hash to open it on Sepolia Etherscan.
6. Repeat with **USDT** (the hot wallet holds the USDT minted in step 4.7, and ETH for gas).

---

## 9. Moving deposits into the hot wallet (manual sweep)

Deposits stay on each user's own address. Withdrawals are paid from the hot wallet. So top up the hot wallet from deposit
addresses regularly:

1. Open the **sweeper MetaMask** (the one with the 24 words from section 1). Its accounts follow the same path Helium
   uses (`m/44'/60'/0'/0/i`): **Account 1** = user deposit index 0, **Account 2** = index 1, and so on.
   Click **Add account** until you reach the index you need. (Admin → **Custody & Ops** → HD table → **Next Index** shows
   how many addresses exist.)
2. From the account holding deposits, **Send** to the hot wallet address. For ETH, leave a little for gas.
3. For USDT on a deposit address, that address first needs a little ETH for gas: send it ~0.002 SepoliaETH, then send the
   USDT to the hot wallet.

Users' Helium balances do not change when you sweep: their balance is a ledger entry, and the coins just move between
your own addresses.

---

## 10. Troubleshooting

| You see | Cause | Fix |
|---|---|---|
| AWS_KMS shows **Unconfigured** in admin; signing fails with `custody provider is not healthy: AWS_KMS` | `HELIUM_AWS_KMS_ENABLED` is not `true` on the server | Re-run step 6; check `k3s kubectl -n helium get configmap helium-backend-config -o yaml` over SSM |
| Signing fails with `AccessDeniedException` (KMS) | The k3s role lacks the KMS policy, or the alias is wrong | Step 3a/3b; Key Alias must be exactly `alias/helium-eth-hot` |
| User clicks **Create ETH address** and gets an error; backend log says `ETH HD Wallet not configured` | No xpub saved | Step 7a |
| Log says `Ethereum chainId mismatch: expected=...` | The RPC URL is not Sepolia, or Expected Chain ID is wrong | RPC must be a Sepolia URL; Chain ID `11155111` |
| Deposit never shows up | Chain monitor off, RPC wrong, or sent on another network | Check MetaMask was on Sepolia; check the backend log for `ETH` RPC errors; check `HELIUM_WALLET_CHAIN_MONITOR_ENABLED=true` |
| Withdrawal stays approved and never broadcasts | Hot wallet out of ETH for gas, or out of USDT | Step 5 / step 4.7, or sweep (section 9) |
| `withdrawals are disabled` | Withdrawals off on the network profile | Step 7c |
| Confirm page says **Turn on two-step verification first** | User has no authenticator | Step 8, two-step verification |

Backend logs over SSM: `k3s kubectl -n helium logs deployment/helium-backend --since=15m`.

---

## 11. Mainnet checklist (do not start until testnet works end to end)

1. **Legal first.** Holding customers' crypto and running an exchange is a regulated activity in most countries
   (registration, KYC/AML, travel rule, audits). Get legal advice before taking real customer funds.
2. **New keys.** A new 24-word seed (ideally generated on a hardware wallet such as Ledger/Trezor, then export the xpub
   from it), and a new KMS key (`alias/helium-eth-hot-mainnet`). Never reuse testnet keys.
3. **Profile `production`.** `SPRING_PROFILES_ACTIVE=production` turns on the startup safety checks
   (`ProductionReadinessValidator`). It refuses to start unless all of these hold:
   - at least **2 independent RPC providers** in `HELIUM_ETH_RPC_NODES` (mainnet Alchemy + Infura) and
     `HELIUM_WALLET_BLOCKCHAIN_CONSENSUS_MINIMUM_HEALTHY_PROVIDERS=2`, `..._MINIMUM_AGREEMENT=2`;
   - `HELIUM_BTC_RPC_NODES` and `HELIUM_SOL_RPC_NODES` set, and `HELIUM_SOL_FEE_PAYER` valid. These are checked even if you
     only run ETH, so ETH-only mainnet needs a small change to the validator first;
   - sanctions screening: `HELIUM_SANCTIONS_BASE_URL` + `HELIUM_SANCTIONS_API_TOKEN`. Needs a small adapter service that
     implements Helium's `POST /v1/screening/addresses` and calls a real provider (for example Chainalysis's free
     sanctions API);
   - every wallet worker on, email on, no default secrets, an ACTIVE custody key for each withdrawal-enabled network.
4. **Network profiles:** ETH and USDT_ERC20 Expected Chain ID `1`; USDT contract
   `0xdAC17F958D2ee523a2206206994597C13D831ec7`, decimals `6`; explorer `https://etherscan.io/tx/{txHash}`.
5. **Limits:** review the daily withdrawal limits (`helium.wallet.risk.daily-eth-limit`, `daily-usdt-limit`) and keep only a
   small float in the hot wallet; keep the rest in a cold wallet you control.
6. **Start tiny:** deposit and withdraw a few dollars yourself first, then a closed group, then open it up.

---

## Appendix: BTC and SOL (not covered above)

**BTC.** Needs your own **Bitcoin Core** node with a watch-only wallet (hosted RPC providers do not offer the wallet RPCs
Helium uses: `importdescriptors`, `walletcreatefundedpsbt`, `finalizepsbt`). On this server that means more disk
(signet/testnet4 is small; mainnet ~700 GB, or pruned). Signing must be **BTC_PSBT** through **OFFLINE** (the backend writes
`<withdrawalId>.request.json` to `HELIUM_OFFLINE_CUSTODY_RESPONSE_DIRECTORY`; you sign the PSBT in Sparrow/Electrum holding
the seed and drop `<withdrawalId>.signature` back) or a **REMOTE_SIGNER** service you run. AWS KMS cannot do BTC here
(section 0, point 3). xpub: Ian Coleman tool, coin **BTC - Bitcoin Testnet**, **BIP84** tab, path `m/84'/1'/0'/0`
(mainnet: **BTC - Bitcoin**, `m/84'/0'/0'/0`). Admin: **Configure HD wallet** → **BTC (Native SegWit)**, pick the
**BTC Network Profile**, and fill **Bitcoin Core Watch Wallet**.

**SOL / USDT_SPL.** Solana keys cannot be derived from an xpub. Create Ed25519 keys (for example HashiCorp Vault Transit
keys of type `ed25519`, one per deposit address), then import them in admin → **Import SOL pool**, one line each:
`base58Address,keyAlias,v1`. Set `HELIUM_SOL_RPC_NODES` (devnet: `https://api.devnet.solana.com`), `HELIUM_SOL_FEE_PAYER`
(the hot wallet public key), `HELIUM_VAULT_ADDRESS` and `HELIUM_VAULT_TOKEN`, and bootstrap a SOL custody key with
algorithm **ED25519**. SOL deposits are not auto-swept either.

**Local development only.** With `SPRING_PROFILES_ACTIVE=local`, `HELIUM_LOCAL_DEV_CUSTODY_ENABLED=true` and
`HELIUM_LOCAL_DEV_ETH_XPRV` / `HELIUM_LOCAL_DEV_BTC_XPRV`, the `LOCAL_DEV_HD` signer can sign everything, including sweeps,
against local chains (`docker compose -f docker-compose.blockchain-certification.yml up -d bitcoin anvil solana`).
It is refused under the `staging` and `production` profiles, so it never runs on the server.
