"use client";

import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Dialog } from "@/components/ui/dialog";
import { Field, Input, Textarea } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { Select } from "@/components/ui/select";
import { Stat } from "@/components/ui/stat";
import { EmptyState, ErrorState, LoadingState } from "@/components/ui/state";
import { Switch } from "@/components/ui/switch";
import { DataTable } from "@/components/ui/table";
import { toast } from "@/components/ui/toast";
import { heliumApi } from "@/lib/api/client";
import { errorMessage } from "@/lib/api/errors";
import type { AdminBlockchainNetworkView, AdminCustodyKeyView, AdminHotColdPolicyView, SolPoolEntrySeed } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { formatAmount, truncateMiddle } from "@/lib/utils/format";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

function defaultDerivationPath(network: string, btcParams: string): string {
  if (network === "BTC") {
    return btcParams === "MAINNET" ? "m/84'/0'/0'/0" : "m/84'/1'/0'/0";
  }
  return "m/44'/60'/0'/0";
}

function defaultAlgorithmForAsset(assetCode: string): string {
  if (assetCode === "BTC") return "BTC_PSBT";
  if (assetCode === "SOL") return "ED25519";
  return "SECP256K1_ECDSA";
}

function parsePoolLines(raw: string): SolPoolEntrySeed[] {
  return raw
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean)
    .map((line) => {
      const [address = "", keyAlias = "", keyVersion = "v1"] = line.split(",").map((part) => part.trim());
      return { address, keyAlias, keyVersion: keyVersion || "v1" };
    });
}

export function WalletCustodySetupPanel({ existingKeys }: Readonly<{ existingKeys: AdminCustodyKeyView[] }>) {
  const queryClient = useQueryClient();
  const hdQuery = useQuery({ queryKey: queryKeys.adminHdWallets, queryFn: heliumApi.adminHdWallets });
  const providersQuery = useQuery({ queryKey: queryKeys.adminCustodyProviders, queryFn: heliumApi.adminCustodyProviders });
  const networksQuery = useQuery({ queryKey: queryKeys.adminWalletNetworks, queryFn: heliumApi.adminWalletNetworks });
  const policiesQuery = useQuery({ queryKey: queryKeys.adminHotColdPolicies, queryFn: heliumApi.adminHotColdPolicies });

  const [hdModalOpen, setHdModalOpen] = useState(false);
  const [hdNetwork, setHdNetwork] = useState("ETH");
  const [hdBtcParams, setHdBtcParams] = useState("TESTNET3");
  const [hdPath, setHdPath] = useState("m/44'/60'/0'/0");
  const [hdXpub, setHdXpub] = useState("");
  const [hdWatchWallet, setHdWatchWallet] = useState("");

  const [poolModalOpen, setPoolModalOpen] = useState(false);
  const [poolNetwork, setPoolNetwork] = useState("SOL");
  const [poolProvider, setPoolProvider] = useState("HASHICORP_VAULT");
  const [poolLines, setPoolLines] = useState("");

  const [keyModalOpen, setKeyModalOpen] = useState(false);
  const [keyAsset, setKeyAsset] = useState("ETH");
  const [keyProvider, setKeyProvider] = useState("HASHICORP_VAULT");
  const [keyAlgorithm, setKeyAlgorithm] = useState("SECP256K1_ECDSA");
  const [keyAlias, setKeyAlias] = useState("");
  const [keyVersion, setKeyVersion] = useState("v1");
  const [keyPublicHex, setKeyPublicHex] = useState("");

  const [editingNetwork, setEditingNetwork] = useState<AdminBlockchainNetworkView | null>(null);
  const [netChainId, setNetChainId] = useState("");
  const [netContract, setNetContract] = useState("");
  const [netDecimals, setNetDecimals] = useState("");
  const [netDeposit, setNetDeposit] = useState(true);
  const [netWithdraw, setNetWithdraw] = useState(true);
  const [netSweep, setNetSweep] = useState(false);
  const [netMinSweep, setNetMinSweep] = useState("0");
  const [netWithdrawFee, setNetWithdrawFee] = useState("0");
  const [netExplorer, setNetExplorer] = useState("");

  const [policyModalOpen, setPolicyModalOpen] = useState(false);
  const [policyAsset, setPolicyAsset] = useState("ETH");
  const [policyNetwork, setPolicyNetwork] = useState("ETH");
  const [policyHot, setPolicyHot] = useState("");
  const [policyCold, setPolicyCold] = useState("");
  const [policyMaxHot, setPolicyMaxHot] = useState("10");
  const [policyTargetHot, setPolicyTargetHot] = useState("2");
  const [policyMinGas, setPolicyMinGas] = useState("0.05");
  const [policySweepEnabled, setPolicySweepEnabled] = useState(true);

  const saveHd = useMutation({
    mutationFn: heliumApi.adminConfigureHdChain,
    onSuccess: (saved) => {
      toast(`${saved.networkCode} HD wallet saved`, "success");
      setHdModalOpen(false);
      setHdXpub("");
      void queryClient.invalidateQueries({ queryKey: queryKeys.adminHdWallets });
    },
    onError: (err) => toast(errorMessage(err), "danger")
  });

  const importPool = useMutation({
    mutationFn: heliumApi.adminImportSolPool,
    onSuccess: (res) => {
      toast(`Imported ${res.importedCount} ${res.networkCode} deposit addresses`, "success");
      setPoolModalOpen(false);
      setPoolLines("");
      void queryClient.invalidateQueries({ queryKey: queryKeys.adminHdWallets });
    },
    onError: (err) => toast(errorMessage(err), "danger")
  });

  const bootstrapKey = useMutation({
    mutationFn: heliumApi.adminBootstrapCustodyKey,
    onSuccess: (saved) => {
      toast(`Registered initial ${saved.assetCode} custody key`, "success");
      setKeyModalOpen(false);
      setKeyAlias("");
      setKeyPublicHex("");
      void queryClient.invalidateQueries({ queryKey: queryKeys.adminCustodyKeys });
    },
    onError: (err) => toast(errorMessage(err), "danger")
  });

  const updateNetwork = useMutation({
    mutationFn: ({ code, body }: { code: string; body: Parameters<typeof heliumApi.adminUpdateWalletNetwork>[1] }) =>
      heliumApi.adminUpdateWalletNetwork(code, body),
    onSuccess: (saved) => {
      toast(`Updated ${saved.networkCode} network profile`, "success");
      setEditingNetwork(null);
      void queryClient.invalidateQueries({ queryKey: queryKeys.adminWalletNetworks });
    },
    onError: (err) => toast(errorMessage(err), "danger")
  });

  const savePolicy = useMutation({
    mutationFn: heliumApi.adminUpsertHotColdPolicy,
    onSuccess: (saved) => {
      toast(`Saved ${saved.networkCode} sweep policy`, "success");
      setPolicyModalOpen(false);
      void queryClient.invalidateQueries({ queryKey: queryKeys.adminHotColdPolicies });
    },
    onError: (err) => toast(errorMessage(err), "danger")
  });

  const chains = hdQuery.data?.chains ?? [];
  const configuredNetworks = new Set(chains.map((c) => c.networkCode));
  const missingHd: string[] = [];
  if (!configuredNetworks.has("BTC")) missingHd.push("BTC");
  if (!configuredNetworks.has("ETH")) missingHd.push("ETH");

  const providers = providersQuery.data ?? [];
  const healthyProviders = providers.filter((p) => p.healthy);
  const networks = networksQuery.data ?? [];
  const policies = policiesQuery.data ?? [];

  const openHdDialog = (network = "ETH") => {
    setHdNetwork(network);
    const defaultParams = "TESTNET3";
    setHdBtcParams(defaultParams);
    setHdPath(defaultDerivationPath(network, defaultParams));
    setHdXpub("");
    setHdWatchWallet("");
    saveHd.reset();
    setHdModalOpen(true);
  };

  const openNetworkEditor = (net: AdminBlockchainNetworkView) => {
    setEditingNetwork(net);
    setNetChainId(net.expectedChainId ?? "");
    setNetContract(net.tokenContractAddress ?? "");
    setNetDecimals(net.tokenDecimals == null ? "" : String(net.tokenDecimals));
    setNetDeposit(net.depositEnabled);
    setNetWithdraw(net.withdrawalEnabled);
    setNetSweep(net.sweepEnabled);
    setNetMinSweep(String(net.minSweepAmount));
    setNetWithdrawFee(String(net.withdrawalFee));
    setNetExplorer(net.explorerTxUrlTemplate ?? "");
    updateNetwork.reset();
  };

  const openPolicyEditor = (policy?: AdminHotColdPolicyView) => {
    setPolicyAsset(policy?.assetCode ?? "ETH");
    setPolicyNetwork(policy?.networkCode ?? "ETH");
    setPolicyHot(policy?.hotAddress ?? "");
    setPolicyCold(policy?.coldAddress ?? "");
    setPolicyMaxHot(policy ? String(policy.maxHotBalance) : "10");
    setPolicyTargetHot(policy ? String(policy.targetHotBalance) : "2");
    setPolicyMinGas(policy ? String(policy.minGasReserve) : "0.05");
    setPolicySweepEnabled(policy?.sweepEnabled ?? true);
    savePolicy.reset();
    setPolicyModalOpen(true);
  };

  return (
    <div className="space-y-5">
      {missingHd.length > 0 ? (
        <Notice title="Deposit address generation requires HD wallet setup" tone="warning">
          {missingHd.join(" and ")} {missingHd.length === 1 ? "does" : "do"} not have an extended public key (xpub/zpub/tpub/vpub) configured in{" "}
          <span className="font-mono text-xs">hd_wallet_chains</span>. Users clicking Create deposit address on those networks will see an unconfigured wallet error until you add one below.
        </Notice>
      ) : null}

      <Card>
        <CardHeader
          actions={
            <div className="flex flex-wrap gap-2">
              <Button onClick={() => setPoolModalOpen(true)} size="sm" variant="secondary">
                Import SOL pool
              </Button>
              <Button onClick={() => openHdDialog(missingHd[0] ?? "ETH")} size="sm">
                Configure HD wallet
              </Button>
            </div>
          }
        >
          <CardTitle>HD Wallets &amp; Deposit Address Derivation</CardTitle>
          <CardDescription>
            Store account external-chain extended public keys (<span className="font-mono text-xs">/0</span>) for BTC and ETH/ERC-20, plus pre-provisioned Ed25519 pools for Solana. Never paste private keys or xprv values here.
          </CardDescription>
        </CardHeader>
        <div className="grid grid-cols-2 gap-4 border-b border-border/70 px-5 py-4 lg:grid-cols-4">
          <Stat label="Configured HD Chains" value={hdQuery.isLoading ? "…" : chains.length} />
          <Stat label="SOL Address Pool" value={hdQuery.data?.availableSolPool ?? "—"} />
          <Stat label="USDT SPL Address Pool" value={hdQuery.data?.availableUsdtSplPool ?? "—"} />
          <Stat label="Healthy Custody Signers" value={providersQuery.isLoading ? "…" : healthyProviders.length} />
        </div>
        {hdQuery.isLoading ? (
          <LoadingState className="border-0 bg-transparent shadow-none" label="Loading HD wallet configuration" rows={2} />
        ) : hdQuery.isError ? (
          <div className="p-4">
            <ErrorState error={hdQuery.error} onRetry={() => void hdQuery.refetch()} title="HD wallets didn't load" />
          </div>
        ) : !chains.length ? (
          <EmptyState
            action={
              <Button onClick={() => openHdDialog("ETH")} size="sm">
                Add ETH or BTC xpub
              </Button>
            }
            detail="Add your BTC (BIP-84) and ETH (BIP-44) external-chain extended public keys to enable deterministic user deposit addresses."
            framed={false}
            title="No HD wallets configured"
          />
        ) : (
          <DataTable
            caption="Configured HD chains"
            columns={["Network", "Path", "Scheme", "BTC Profile", "Watch Wallet", "Next Index", "Masked Key", { label: "Action", align: "right" }]}
            framed={false}
            minWidth={780}
            rowKey={(i) => chains[i].id}
            rows={chains.map((chain) => [
              <span className="font-medium text-pearl" key="net">{chain.networkCode}</span>,
              <span className="font-mono text-xs" key="path">{chain.derivationPath}</span>,
              chain.derivationScheme,
              chain.btcNetworkParams,
              chain.watchWalletName || <span className="text-mist">—</span>,
              <span className="num" key="idx">{chain.currentIndex}</span>,
              <span className="font-mono text-xs text-mist" key="xpub">{chain.maskedXpub}</span>,
              <Button key="edit" onClick={() => openHdDialog(chain.networkCode)} size="sm" variant="ghost">
                Update
              </Button>
            ])}
          />
        )}
      </Card>

      <Card>
        <CardHeader
          actions={
            <Button
              onClick={() => {
                bootstrapKey.reset();
                const firstHealthy = healthyProviders[0]?.providerName ?? providers[0]?.providerName ?? "HASHICORP_VAULT";
                setKeyProvider(firstHealthy);
                setKeyAlgorithm(defaultAlgorithmForAsset(keyAsset));
                setKeyModalOpen(true);
              }}
              size="sm"
              variant="secondary"
            >
              Bootstrap custody key
            </Button>
          }
        >
          <CardTitle>Custody Signing Backends</CardTitle>
          <CardDescription>
            Live signing providers detected from environment config. Initial keys can be bootstrapped here; live rotations require maker/checker governance approval.
          </CardDescription>
        </CardHeader>
        {providers.length ? (
          <div className="flex flex-wrap gap-2 px-5 pb-4">
            {providers.map((provider) => (
              <div className="well flex items-center gap-2 rounded-md px-3 py-1.5 text-xs" key={provider.providerName}>
                <span className="font-mono text-pearl">{provider.providerName}</span>
                <Badge tone={provider.healthy ? "success" : "neutral"}>{provider.healthy ? "Healthy" : "Unconfigured"}</Badge>
              </div>
            ))}
          </div>
        ) : null}
      </Card>

      <Card>
        <CardHeader>
          <CardTitle>Blockchain Network Profiles</CardTitle>
          <CardDescription>
            Set expected chain IDs (for example <span className="font-mono text-xs">11155111</span> for Sepolia or <span className="font-mono text-xs">test</span> for BTC Testnet3), fees, and deposit/withdrawal/sweep flags.
          </CardDescription>
        </CardHeader>
        {networksQuery.isLoading ? (
          <LoadingState className="border-0 bg-transparent shadow-none" label="Loading networks" rows={3} />
        ) : networksQuery.isError ? (
          <div className="p-4">
            <ErrorState error={networksQuery.error} onRetry={() => void networksQuery.refetch()} title="Networks didn't load" />
          </div>
        ) : !networks.length ? (
          <EmptyState framed={false} title="No networks registered" />
        ) : (
          <DataTable
            caption="Blockchain networks"
            columns={["Network", "Asset", "Chain ID", "Deposits", "Withdrawals", "Sweep", { label: "Fee", align: "right" }, { label: "Action", align: "right" }]}
            framed={false}
            minWidth={780}
            rowKey={(i) => networks[i].networkCode}
            rows={networks.map((net) => [
              <span className="font-medium text-pearl" key="code">{net.networkCode}</span>,
              net.assetCode,
              <span className="font-mono text-xs text-mist" key="cid">{net.expectedChainId ?? "Any"}</span>,
              <Badge key="dep" tone={net.depositEnabled ? "success" : "neutral"}>{net.depositEnabled ? "On" : "Off"}</Badge>,
              <Badge key="wd" tone={net.withdrawalEnabled ? "success" : "neutral"}>{net.withdrawalEnabled ? "On" : "Off"}</Badge>,
              <Badge key="sw" tone={net.sweepEnabled ? "success" : "neutral"}>{net.sweepEnabled ? "On" : "Off"}</Badge>,
              <span className="num" key="fee">{formatAmount(net.withdrawalFee)}</span>,
              <Button key="edit" onClick={() => openNetworkEditor(net)} size="sm" variant="ghost">
                Edit
              </Button>
            ])}
          />
        )}
      </Card>

      <Card>
        <CardHeader
          actions={
            <Button onClick={() => openPolicyEditor()} size="sm" variant="secondary">
              Configure sweep policy
            </Button>
          }
        >
          <CardTitle>Hot &amp; Cold Sweep Policies</CardTitle>
          <CardDescription>
            Consolidates confirmed user deposit addresses into your hot custody wallet when <span className="font-mono text-xs">HELIUM_WALLET_SWEEP_ENABLED=true</span>.
          </CardDescription>
        </CardHeader>
        {!policies.length ? (
          <EmptyState detail="Add a policy per network to specify the hot custody destination and cold treasury address." framed={false} title="No sweep policies configured" />
        ) : (
          <DataTable
            caption="Hot/cold sweep policies"
            columns={["Network", "Hot Address", "Cold Address", { label: "Max Hot", align: "right" }, "Sweep", { label: "Action", align: "right" }]}
            framed={false}
            minWidth={760}
            rowKey={(i) => policies[i].id}
            rows={policies.map((p) => [
              `${p.assetCode} · ${p.networkCode}`,
              <span className="font-mono text-xs" key="hot">{truncateMiddle(p.hotAddress, 10, 8)}</span>,
              <span className="font-mono text-xs" key="cold">{truncateMiddle(p.coldAddress, 10, 8)}</span>,
              <span className="num" key="max">{formatAmount(p.maxHotBalance)}</span>,
              <Badge key="sw" tone={p.sweepEnabled ? "success" : "neutral"}>{p.sweepEnabled ? "Enabled" : "Paused"}</Badge>,
              <Button key="edit" onClick={() => openPolicyEditor(p)} size="sm" variant="ghost">
                Edit
              </Button>
            ])}
          />
        )}
      </Card>

      <Dialog
        description="Derives deposit addresses deterministically without storing private keys in Helium."
        onClose={() => setHdModalOpen(false)}
        open={hdModalOpen}
        size="md"
        title="Configure HD Wallet"
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            saveHd.mutate({
              networkCode: hdNetwork,
              xpub: hdXpub.trim(),
              derivationPath: hdPath.trim(),
              derivationScheme: hdNetwork === "BTC" ? "BIP84_P2WPKH" : "BIP44_EVM",
              btcNetworkParams: hdNetwork === "BTC" ? hdBtcParams : "MAINNET",
              watchWalletName: hdNetwork === "BTC" && hdWatchWallet.trim() ? hdWatchWallet.trim() : undefined
            });
          }}
        >
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Network">
              <Select
                label="HD Network"
                onValueChange={(value) => {
                  setHdNetwork(value);
                  setHdPath(defaultDerivationPath(value, hdBtcParams));
                }}
                options={[
                  { value: "ETH", label: "ETH (and USDT_ERC20)" },
                  { value: "BTC", label: "BTC (Native SegWit)" }
                ]}
                value={hdNetwork}
              />
            </Field>
            {hdNetwork === "BTC" ? (
              <Field label="BTC Network Profile">
                <Select
                  label="BTC Network Profile"
                  onValueChange={(value) => {
                    setHdBtcParams(value);
                    setHdPath(defaultDerivationPath("BTC", value));
                  }}
                  options={[
                    { value: "MAINNET", label: "MAINNET (bc1q...)" },
                    { value: "TESTNET3", label: "TESTNET3 (tb1q...)" },
                    { value: "REGTEST", label: "REGTEST (bcrt1q...)" }
                  ]}
                  value={hdBtcParams}
                />
              </Field>
            ) : null}
          </div>
          <Field hint="Use your external-chain extended public key ending in /0 (e.g. m/84'/1'/0'/0 or m/44'/60'/0'/0)." label="Derivation Path">
            <Input onChange={(e) => setHdPath(e.target.value)} required value={hdPath} />
          </Field>
          <Field hint="Public key only (xpub / zpub / tpub / vpub). Never paste an xprv or mnemonic." label="Extended Public Key (xpub)">
            <Textarea
              className="min-h-20 font-mono text-xs"
              onChange={(e) => setHdXpub(e.target.value)}
              placeholder={hdNetwork === "BTC" ? "tpub... / vpub... / xpub... / zpub..." : "xpub..."}
              required
              value={hdXpub}
            />
          </Field>
          {hdNetwork === "BTC" ? (
            <Field hint="Optional Bitcoin Core watch-only wallet name for automatic descriptor import and PSBT funding." label="Bitcoin Core Watch Wallet (optional)">
              <Input onChange={(e) => setHdWatchWallet(e.target.value)} placeholder="e.g. helium-watch" value={hdWatchWallet} />
            </Field>
          ) : null}
          {saveHd.isError ? <Notice tone="danger">{errorMessage(saveHd.error)}</Notice> : null}
          <div className="flex justify-end gap-2">
            <Button onClick={() => setHdModalOpen(false)} type="button" variant="ghost">
              Cancel
            </Button>
            <Button disabled={saveHd.isPending} type="submit">
              {saveHd.isPending ? "Saving…" : "Save HD Wallet"}
            </Button>
          </div>
        </form>
      </Dialog>

      <Dialog
        description="Solana uses Ed25519 keys that cannot be non-hardened derived from a BIP-32 xpub."
        onClose={() => setPoolModalOpen(false)}
        open={poolModalOpen}
        size="md"
        title="Import SOL Deposit Address Pool"
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            importPool.mutate({
              networkCode: poolNetwork,
              custodyProvider: poolProvider.trim(),
              entries: parsePoolLines(poolLines)
            });
          }}
        >
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Network">
              <Select
                label="Pool Network"
                onValueChange={setPoolNetwork}
                options={[
                  { value: "SOL", label: "SOL" },
                  { value: "USDT_SPL", label: "USDT_SPL" }
                ]}
                value={poolNetwork}
              />
            </Field>
            <Field label="Custody Provider">
              <Input onChange={(e) => setPoolProvider(e.target.value)} required value={poolProvider} />
            </Field>
          </div>
          <Field hint="One entry per line: base58Address,keyAlias[,keyVersion]" label="Address Entries">
            <Textarea
              className="min-h-28 font-mono text-xs"
              onChange={(e) => setPoolLines(e.target.value)}
              placeholder="4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU,sol-dep-0,v1"
              required
              value={poolLines}
            />
          </Field>
          {importPool.isError ? <Notice tone="danger">{errorMessage(importPool.error)}</Notice> : null}
          <div className="flex justify-end gap-2">
            <Button onClick={() => setPoolModalOpen(false)} type="button" variant="ghost">
              Cancel
            </Button>
            <Button disabled={importPool.isPending} type="submit">
              {importPool.isPending ? "Importing…" : "Import Pool"}
            </Button>
          </div>
        </form>
      </Dialog>

      <Dialog
        description="Registers the first ACTIVE signing key for an asset. Subsequent rotations require governance approval."
        onClose={() => setKeyModalOpen(false)}
        open={keyModalOpen}
        size="md"
        title="Bootstrap Initial Custody Key"
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            bootstrapKey.mutate({
              assetCode: keyAsset,
              keyAlias: keyAlias.trim(),
              keyVersion: keyVersion.trim() || "v1",
              provider: keyProvider,
              algorithm: keyAlgorithm,
              publicKeyHex: keyPublicHex.trim() || undefined
            });
          }}
        >
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Asset">
              <Select
                label="Custody Asset"
                onValueChange={(value) => {
                  setKeyAsset(value);
                  setKeyAlgorithm(defaultAlgorithmForAsset(value));
                }}
                options={[
                  { value: "ETH", label: "ETH" },
                  { value: "BTC", label: "BTC" },
                  { value: "SOL", label: "SOL" }
                ]}
                value={keyAsset}
              />
            </Field>
            <Field label="Provider">
              <Select
                label="Custody Provider"
                onValueChange={setKeyProvider}
                options={(providers.length ? providers : [
                  { providerName: "HASHICORP_VAULT", healthy: false },
                  { providerName: "AWS_KMS", healthy: false },
                  { providerName: "OFFLINE", healthy: false },
                  { providerName: "REMOTE_SIGNER", healthy: false }
                ]).map((p) => ({
                  value: p.providerName,
                  label: `${p.providerName}${p.healthy ? "" : " (unconfigured)"}`
                }))}
                value={keyProvider}
              />
            </Field>
          </div>
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Algorithm">
              <Select
                label="Signing Algorithm"
                onValueChange={setKeyAlgorithm}
                options={[
                  { value: "SECP256K1_ECDSA", label: "SECP256K1_ECDSA" },
                  { value: "BTC_PSBT", label: "BTC_PSBT" },
                  { value: "ED25519", label: "ED25519" }
                ]}
                value={keyAlgorithm}
              />
            </Field>
            <Field label="Key Version">
              <Input onChange={(e) => setKeyVersion(e.target.value)} required value={keyVersion} />
            </Field>
          </div>
          <Field hint="Key name/ARN in Vault/KMS/Remote Signer (e.g. helium-eth-hot or dev-eth)." label="Key Alias">
            <Input onChange={(e) => setKeyAlias(e.target.value)} placeholder="helium-eth-hot" required value={keyAlias} />
          </Field>
          <Field hint="Required for BTC SECP256K1_ECDSA (33-byte compressed hex) and recommended for ETH key recovery verification." label="Public Key Hex (optional for BTC_PSBT)">
            <Input className="font-mono text-xs" onChange={(e) => setKeyPublicHex(e.target.value)} placeholder="0x04... or 02..." value={keyPublicHex} />
          </Field>
          {existingKeys.some((k) => k.assetCode === keyAsset && k.status === "ACTIVE") ? (
            <Notice tone="warning">
              {keyAsset} already has an ACTIVE key. Submitting will be rejected; use governance rotation for live keys.
            </Notice>
          ) : null}
          {bootstrapKey.isError ? <Notice tone="danger">{errorMessage(bootstrapKey.error)}</Notice> : null}
          <div className="flex justify-end gap-2">
            <Button onClick={() => setKeyModalOpen(false)} type="button" variant="ghost">
              Cancel
            </Button>
            <Button disabled={bootstrapKey.isPending} type="submit">
              {bootstrapKey.isPending ? "Registering…" : "Register Key"}
            </Button>
          </div>
        </form>
      </Dialog>

      <Dialog
        description="Controls chain identity checks, fees, and deposit/withdrawal/sweep availability."
        onClose={() => setEditingNetwork(null)}
        open={Boolean(editingNetwork)}
        size="md"
        title={editingNetwork ? `Edit ${editingNetwork.networkCode} Network` : "Edit Network"}
      >
        {editingNetwork ? (
          <form
            className="space-y-4"
            onSubmit={(e) => {
              e.preventDefault();
              updateNetwork.mutate({
                code: editingNetwork.networkCode,
                body: {
                  expectedChainId: netChainId.trim() || null,
                  tokenContractAddress: netContract.trim() || null,
                  tokenDecimals: netDecimals.trim() ? Number(netDecimals) : null,
                  depositEnabled: netDeposit,
                  withdrawalEnabled: netWithdraw,
                  sweepEnabled: netSweep,
                  minSweepAmount: netMinSweep.trim() || "0",
                  withdrawalFee: netWithdrawFee.trim() || "0",
                  explorerTxUrlTemplate: netExplorer.trim() || null
                }
              });
            }}
          >
            <Field hint="ETH: 1 (Mainnet), 11155111 (Sepolia), 31337 (Anvil). BTC: main, test, regtest." label="Expected Chain ID">
              <Input onChange={(e) => setNetChainId(e.target.value)} placeholder="11155111 or test" value={netChainId} />
            </Field>
            <div className="grid gap-3 sm:grid-cols-2">
              <Field label="Min Sweep Amount">
                <Input onChange={(e) => setNetMinSweep(e.target.value)} required value={netMinSweep} />
              </Field>
              <Field label="Withdrawal Fee">
                <Input onChange={(e) => setNetWithdrawFee(e.target.value)} required value={netWithdrawFee} />
              </Field>
            </div>
            {editingNetwork.tokenContractAddress || editingNetwork.networkCode.includes("ERC20") || editingNetwork.networkCode.includes("SPL") ? (
              <div className="grid gap-3 sm:grid-cols-3">
                <Field className="sm:col-span-2" label="Token Contract / Mint">
                  <Input className="font-mono text-xs" onChange={(e) => setNetContract(e.target.value)} value={netContract} />
                </Field>
                <Field label="Decimals">
                  <Input onChange={(e) => setNetDecimals(e.target.value)} type="number" value={netDecimals} />
                </Field>
              </div>
            ) : null}
            <Field label="Explorer Tx URL Template">
              <Input onChange={(e) => setNetExplorer(e.target.value)} placeholder="https://sepolia.etherscan.io/tx/{txHash}" value={netExplorer} />
            </Field>
            <div className="space-y-3 rounded-md border border-border/70 p-3">
              <Switch checked={netDeposit} label="Deposits enabled" onCheckedChange={setNetDeposit} />
              <Switch checked={netWithdraw} label="Withdrawals enabled" onCheckedChange={setNetWithdraw} />
              <Switch checked={netSweep} label="Auto-sweep enabled" onCheckedChange={setNetSweep} />
            </div>
            {updateNetwork.isError ? <Notice tone="danger">{errorMessage(updateNetwork.error)}</Notice> : null}
            <div className="flex justify-end gap-2">
              <Button onClick={() => setEditingNetwork(null)} type="button" variant="ghost">
                Cancel
              </Button>
              <Button disabled={updateNetwork.isPending} type="submit">
                {updateNetwork.isPending ? "Saving…" : "Save Network"}
              </Button>
            </div>
          </form>
        ) : null}
      </Dialog>

      <Dialog
        description="Defines hot custody consolidation target and cold storage thresholds."
        onClose={() => setPolicyModalOpen(false)}
        open={policyModalOpen}
        size="md"
        title="Configure Hot/Cold Sweep Policy"
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            savePolicy.mutate({
              assetCode: policyAsset.trim().toUpperCase(),
              networkCode: policyNetwork.trim().toUpperCase(),
              hotAddress: policyHot.trim(),
              coldAddress: policyCold.trim(),
              maxHotBalance: policyMaxHot.trim(),
              targetHotBalance: policyTargetHot.trim(),
              minGasReserve: policyMinGas.trim(),
              sweepEnabled: policySweepEnabled
            });
          }}
        >
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Asset">
              <Input onChange={(e) => setPolicyAsset(e.target.value)} required value={policyAsset} />
            </Field>
            <Field label="Network">
              <Input onChange={(e) => setPolicyNetwork(e.target.value)} required value={policyNetwork} />
            </Field>
          </div>
          <Field label="Hot Custody Address">
            <Input className="font-mono text-xs" onChange={(e) => setPolicyHot(e.target.value)} required value={policyHot} />
          </Field>
          <Field label="Cold Treasury Address">
            <Input className="font-mono text-xs" onChange={(e) => setPolicyCold(e.target.value)} required value={policyCold} />
          </Field>
          <div className="grid gap-3 sm:grid-cols-3">
            <Field label="Max Hot Balance">
              <Input onChange={(e) => setPolicyMaxHot(e.target.value)} required value={policyMaxHot} />
            </Field>
            <Field label="Target Hot Balance">
              <Input onChange={(e) => setPolicyTargetHot(e.target.value)} required value={policyTargetHot} />
            </Field>
            <Field label="Min Gas Reserve">
              <Input onChange={(e) => setPolicyMinGas(e.target.value)} required value={policyMinGas} />
            </Field>
          </div>
          <Switch checked={policySweepEnabled} label="Sweep enabled" onCheckedChange={setPolicySweepEnabled} />
          {savePolicy.isError ? <Notice tone="danger">{errorMessage(savePolicy.error)}</Notice> : null}
          <div className="flex justify-end gap-2">
            <Button onClick={() => setPolicyModalOpen(false)} type="button" variant="ghost">
              Cancel
            </Button>
            <Button disabled={savePolicy.isPending} type="submit">
              {savePolicy.isPending ? "Saving…" : "Save Policy"}
            </Button>
          </div>
        </form>
      </Dialog>
    </div>
  );
}
