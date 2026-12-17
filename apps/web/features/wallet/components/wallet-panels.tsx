"use client";

import { AssetMark } from "@/components/ui/asset-mark";
import { Badge, statusTone } from "@/components/ui/badge";
import { Button, ButtonLink } from "@/components/ui/button";
import { Card, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { AmountInput, Field, Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { SegmentedControl } from "@/components/ui/segmented";
import { Skeleton } from "@/components/ui/skeleton";
import { MetricRow, Stat } from "@/components/ui/stat";
import { EmptyState, ErrorState, LoadingState } from "@/components/ui/state";
import { DataTable } from "@/components/ui/table";
import { Tabs } from "@/components/ui/tabs";
import { toast } from "@/components/ui/toast";
import { Tooltip } from "@/components/ui/tooltip";
import { heliumApi } from "@/lib/api/client";
import { errorMessage } from "@/lib/api/errors";
import type { DepositAddress, WalletAssetNetwork, WithdrawalRecord, WithdrawalView } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { cn } from "@/lib/utils/cn";
import { formatAmount, formatUsd, humanize, shortDate, truncateMiddle } from "@/lib/utils/format";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Check, Copy, ExternalLink, MailCheck } from "lucide-react";
import { useState } from "react";
import { useWalletValuation } from "../valuation";

/* ---- Networks ------------------------------------------------------------ */

/** The networks the wallet service supports. Each carries its own native asset. */
export const NETWORKS = [
  { asset: "BTC", network: "BTC", name: "Bitcoin", confirmations: 6, decimals: 8, minWithdrawal: 0.0001, fee: 0.00001, address: /^((bc1|tb1|bcrt1)[a-z0-9]{8,87}|[123mn][a-km-zA-HJ-NP-Z1-9]{25,34})$/i },
  { asset: "ETH", network: "ETH", name: "Ethereum", confirmations: 12, decimals: 18, minWithdrawal: 0.001, fee: 0.0005, address: /^0x[0-9a-fA-F]{40}$/ },
  { asset: "SOL", network: "SOL", name: "Solana", confirmations: 32, decimals: 9, minWithdrawal: 0.01, fee: 0.000005, address: /^[1-9A-HJ-NP-Za-km-z]{32,44}$/ }
] as const;

type UiNetworkOption = {
  asset: string;
  network: string;
  name: string;
  networkFamily: string;
  confirmations: number;
  decimals: number;
  minWithdrawal: number;
  fee: number;
  depositEnabled: boolean;
  withdrawalEnabled: boolean;
  explorerTxUrlTemplate: string | null;
  addressPattern: RegExp;
};

function addressRegexForFamily(family: string): RegExp {
  const upper = family.toUpperCase();
  if (upper === "BTC") return /^((bc1|tb1|bcrt1)[a-z0-9]{8,87}|[123mn][a-km-zA-HJ-NP-Z1-9]{25,34})$/i;
  if (upper === "ETH") return /^0x[0-9a-fA-F]{40}$/;
  if (upper === "SOL") return /^[1-9A-HJ-NP-Za-km-z]{32,44}$/;
  return /^.{8,160}$/;
}

function toUiOptions(apiAssets: WalletAssetNetwork[] | undefined): UiNetworkOption[] {
  if (!apiAssets || apiAssets.length === 0) {
    return NETWORKS.map((n) => ({
      asset: n.asset,
      network: n.network,
      name: n.name,
      networkFamily: n.asset,
      confirmations: n.confirmations,
      decimals: n.decimals,
      minWithdrawal: n.minWithdrawal,
      fee: n.fee,
      depositEnabled: true,
      withdrawalEnabled: true,
      explorerTxUrlTemplate: null,
      addressPattern: n.address
    }));
  }
  return apiAssets.map((item) => ({
    asset: item.asset,
    network: item.network,
    name: item.displayName,
    networkFamily: item.networkFamily,
    confirmations: item.requiredConfirmations,
    decimals: item.scale,
    minWithdrawal: Number(item.minimumWithdrawal),
    fee: Number(item.withdrawalFee),
    depositEnabled: item.depositEnabled,
    withdrawalEnabled: item.withdrawalEnabled,
    explorerTxUrlTemplate: item.explorerTxUrlTemplate,
    addressPattern: addressRegexForFamily(item.networkFamily)
  }));
}

function useWalletNetworkOptions() {
  const query = useQuery({
    queryKey: queryKeys.walletAssets,
    queryFn: heliumApi.walletAssets,
    staleTime: 60_000,
    retry: 1
  });
  return {
    options: toUiOptions(query.data),
    isLoading: query.isLoading
  };
}

const PENDING_WITHDRAWAL_STATUSES = new Set([
  "REQUESTED",
  "VALIDATING",
  "APPROVED",
  "WAITING_SIGN",
  "BUILDING_TRANSACTION",
  "TRANSACTION_BUILT",
  "BUILD_FAILED",
  "WAITING_SIGNER",
  "SIGNING",
  "AWAITING_OFFLINE_SIGNATURE",
  "SIGNED",
  "SIGN_FAILED",
  "WAITING_BROADCAST",
  "BROADCASTING",
  "BROADCAST_FAILED",
  "BROADCASTED",
  "CONFIRMING",
  "CONFIRMATION_FAILED",
  "REORG_DETECTED",
  "REVERTED_ON_CHAIN",
  "CHAIN_REVIEW_REQUIRED",
  "PENDING_CONFIRMATIONS"
]);

function explorerUrl(network: string, kind: "address" | "tx", value: string, template?: string | null) {
  const id = encodeURIComponent(value);
  if (kind === "tx" && template && template.includes("{txHash}")) {
    return template.replace("{txHash}", id);
  }
  const upper = network.toUpperCase();
  if (upper.startsWith("BTC")) return `https://mempool.space/${kind === "address" ? "address" : "tx"}/${id}`;
  if (upper === "ETH" || upper.includes("ERC20")) return `https://etherscan.io/${kind}/${id}`;
  if (upper === "SOL" || upper.includes("SPL")) return `https://solscan.io/${kind === "address" ? "account" : "tx"}/${id}`;
  return null;
}

function useCopy() {
  const [copied, setCopied] = useState<string | null>(null);
  const copy = async (value: string, key: string) => {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(key);
      window.setTimeout(() => setCopied((current) => (current === key ? null : current)), 1600);
    } catch {
      toast("Copying isn't allowed here. Select the text and copy it instead.", "danger");
    }
  };
  return { copied, copy };
}

/* ---- Balances ------------------------------------------------------------ */

export function WalletOverview() {
  const valuation = useWalletValuation();
  if (valuation.isLoading) return <LoadingState label="Loading balances" rows={4} />;
  if (valuation.isError) return <ErrorState error={valuation.error} onRetry={() => void valuation.refetch()} title="Your balances didn't load" />;
  const { rows, totals } = valuation;
  const held = rows.filter((row) => row.total > 0);

  return (
    <div className="space-y-5">
      <section className="panel-raised grid gap-5 rounded-xl p-5 sm:grid-cols-3 sm:p-6">
        <Stat
          detail={totals.unpriced ? `${totals.unpriced} asset${totals.unpriced === 1 ? "" : "s"} without a USDT price ${totals.unpriced === 1 ? "isn't" : "aren't"} counted` : "Priced at the last USDT trade"}
          label="Estimated value"
          size="lg"
          value={valuation.pricesLoading && !totals.total ? <Skeleton className="h-9 w-40" /> : formatUsd(totals.total)}
        />
        <Stat className="sm:self-end" detail="Ready to trade or withdraw" label="Available" value={formatUsd(totals.available)} />
        <Stat className="sm:self-end" detail="Held for open orders and withdrawals" label="In orders" value={formatUsd(totals.locked)} />
      </section>

      <Card>
        <CardHeader>
          <CardTitle>Assets</CardTitle>
        </CardHeader>
        {!held.length ? (
          <EmptyState
            action={<ButtonLink href="/wallet/deposit">Deposit funds</ButtonLink>}
            detail="Balances appear here once your first deposit is credited."
            framed={false}
            title="Your wallet is empty"
          />
        ) : (
          <DataTable
            caption="Assets"
            columns={[
              "Asset",
              { label: "Total", align: "right" },
              { label: "Available", align: "right" },
              { label: "In orders", align: "right" },
              { label: "Value", align: "right" },
              { label: <span className="sr-only">Actions</span>, align: "right" }
            ]}
            framed={false}
            minWidth={720}
            rowKey={(index) => held[index].asset}
            rows={held.map((row) => {
              const network = NETWORKS.find((item) => item.asset === row.asset);
              return [
                <span className="flex items-center gap-3" key="asset">
                  <AssetMark asset={row.asset} />
                  <span className="font-medium text-pearl">{row.asset}</span>
                </span>,
                <span className="font-medium text-pearl" key="total">
                  {formatAmount(row.total)}
                </span>,
                formatAmount(row.available),
                row.locked > 0 ? formatAmount(row.locked) : <span className="text-mist">0</span>,
                row.value === null ? <span className="text-mist">—</span> : formatUsd(row.value),
                <span className="inline-flex gap-1" key="actions">
                  {network ? (
                    <>
                      <ButtonLink href={`/wallet/deposit?asset=${row.asset}`} size="sm" variant="ghost">
                        Deposit
                      </ButtonLink>
                      <ButtonLink href={`/wallet/withdraw?asset=${row.asset}`} size="sm" variant="ghost">
                        Withdraw
                      </ButtonLink>
                    </>
                  ) : null}
                  {row.market ? (
                    <ButtonLink href={`/trade?symbol=${row.market}`} size="sm" variant="ghost">
                      Trade
                    </ButtonLink>
                  ) : null}
                </span>
              ];
            })}
          />
        )}
      </Card>
    </div>
  );
}

/* ---- History ------------------------------------------------------------- */

export function TransferHistory() {
  return (
    <Card>
      <CardHeader>
        <CardTitle>History</CardTitle>
      </CardHeader>
      <div className="px-4 pb-1">
        <Tabs
          label="Transfer history"
          tabs={[
            { value: "deposits", label: "Deposits", content: <DepositHistory /> },
            { value: "withdrawals", label: "Withdrawals", content: <WithdrawalHistory /> }
          ]}
        />
      </div>
    </Card>
  );
}

function TxLink({ network, hash, template }: Readonly<{ network: string; hash: string | null; template?: string | null }>) {
  if (!hash) return <span className="text-mist">—</span>;
  const url = explorerUrl(network, "tx", hash, template);
  const label = <span className="font-mono text-xs">{truncateMiddle(hash, 8, 6)}</span>;
  if (!url) return label;
  return (
    <a className="inline-flex items-center gap-1 text-pearl/90 hover:text-ion" href={url} rel="noreferrer" target="_blank">
      {label}
      <ExternalLink aria-hidden className="h-3 w-3" />
      <span className="sr-only">(opens block explorer)</span>
    </a>
  );
}

export function DepositHistory({ asset }: Readonly<{ asset?: string }>) {
  const { options } = useWalletNetworkOptions();
  const query = useQuery({ queryKey: queryKeys.deposits, queryFn: heliumApi.deposits });
  if (query.isLoading) return <LoadingState className="border-0 bg-transparent p-0 shadow-none" label="Loading deposits" rows={2} />;
  if (query.isError) return <ErrorState error={query.error} onRetry={() => void query.refetch()} title="Deposits didn't load" />;
  const rows = (query.data ?? []).filter((deposit) => !asset || deposit.asset === asset).sort((left, right) => Date.parse(right.createdAt) - Date.parse(left.createdAt));
  if (!rows.length) {
    return <EmptyState detail={asset ? `Deposits of ${asset} appear here as soon as the network sees them.` : "Deposits appear here as soon as the network sees them."} framed={false} title="No deposits yet" />;
  }
  return (
    <DataTable
      caption="Deposits"
      columns={["Date", "Asset", { label: "Amount", align: "right" }, "Transaction", { label: "Confirmations", align: "right" }, "Status"]}
      framed={false}
      minWidth={680}
      rowKey={(index) => rows[index].id}
      rows={rows.map((deposit) => {
        const net = options.find((item) => item.network === deposit.network);
        const required = net?.confirmations;
        const credited = deposit.status === "POSTED_TO_LEDGER" || deposit.status === "POSTED";
        return [
          <span className="text-mist" key="date">
            {shortDate(deposit.createdAt)}
          </span>,
          `${deposit.asset} (${deposit.network})`,
          formatAmount(deposit.amount),
          <TxLink hash={deposit.txHash} key="tx" network={deposit.network} template={net?.explorerTxUrlTemplate} />,
          required && deposit.confirmations < required ? `${deposit.confirmations} of ${required}` : String(deposit.confirmations),
          <Badge key="status" tone={statusTone(deposit.status)}>
            {credited ? "Credited" : humanize(deposit.status)}
          </Badge>
        ];
      })}
    />
  );
}

export function WithdrawalHistory({ pendingOnly = false }: Readonly<{ pendingOnly?: boolean }>) {
  const { options } = useWalletNetworkOptions();
  const query = useQuery({ queryKey: queryKeys.withdrawals, queryFn: heliumApi.withdrawals });
  if (query.isLoading) return <LoadingState className="border-0 bg-transparent p-0 shadow-none" label="Loading withdrawals" rows={2} />;
  if (query.isError) return <ErrorState error={query.error} onRetry={() => void query.refetch()} title="Withdrawals didn't load" />;
  const rows = (query.data ?? [])
    .filter((withdrawal) => !pendingOnly || PENDING_WITHDRAWAL_STATUSES.has(String(withdrawal.queueStatus ?? withdrawal.status)))
    .sort((left, right) => Date.parse(right.createdAt) - Date.parse(left.createdAt));
  if (!rows.length) {
    return <EmptyState detail={pendingOnly ? "Withdrawals you request show their progress here." : "Withdrawals you request are listed here."} framed={false} title={pendingOnly ? "Nothing on its way" : "No withdrawals yet"} />;
  }
  if (pendingOnly) return <PendingWithdrawals rows={rows} />;
  return (
    <DataTable
      caption="Withdrawals"
      columns={["Date", "Asset", { label: "Amount", align: "right" }, { label: "Fee", align: "right" }, "To", "Transaction", "Status"]}
      framed={false}
      minWidth={760}
      rowKey={(index) => rows[index].id}
      rows={rows.map((withdrawal) => {
        const net = options.find((item) => item.network === withdrawal.network);
        const displayStatus = withdrawal.queueStatus && withdrawal.status === "APPROVED" ? withdrawal.queueStatus : withdrawal.status;
        return [
          <span className="text-mist" key="date">
            {shortDate(withdrawal.createdAt)}
          </span>,
          `${withdrawal.asset} (${withdrawal.network})`,
          formatAmount(withdrawal.amount),
          withdrawal.fee === null ? <span className="text-mist">—</span> : formatAmount(withdrawal.fee),
          <Tooltip key="to" label={<span className="font-mono">{withdrawal.destination}</span>}>
            <span className="font-mono text-xs" tabIndex={0}>
              {truncateMiddle(withdrawal.destination, 8, 6)}
            </span>
          </Tooltip>,
          <TxLink hash={withdrawal.txHash} key="tx" network={withdrawal.network} template={net?.explorerTxUrlTemplate} />,
          <Tooltip key="status" label={withdrawal.queueError ?? humanize(displayStatus)}>
            <Badge tone={statusTone(displayStatus)}>
              {humanize(displayStatus)}
            </Badge>
          </Tooltip>
        ];
      })}
    />
  );
}

/** Where a withdrawal is in its journey, as three plain steps. */
function withdrawalStage(status: string): 0 | 1 | 2 {
  if (status === "REQUESTED") return 0;
  if (["BROADCASTED", "CONFIRMING", "PENDING_CONFIRMATIONS", "REORG_DETECTED", "CONFIRMATION_FAILED"].includes(status)) return 2;
  return 1;
}

const STAGES = ["Confirm by email", "Review and signing", "On the network"];

function PendingWithdrawals({ rows }: Readonly<{ rows: WithdrawalRecord[] }>) {
  return (
    <ul className="divide-y divide-border/50">
      {rows.map((withdrawal) => {
        const displayStatus = String(withdrawal.queueStatus && withdrawal.status === "APPROVED" ? withdrawal.queueStatus : withdrawal.status);
        const stage = withdrawalStage(displayStatus);
        return (
          <li className="space-y-3 px-4 py-4" key={withdrawal.id}>
            <div className="flex items-start justify-between gap-3">
              <div className="min-w-0">
                <p className="num text-sm font-medium text-pearl">
                  {formatAmount(withdrawal.amount)} {withdrawal.asset} ({withdrawal.network})
                </p>
                <p className="mt-0.5 truncate font-mono text-xs text-mist">to {truncateMiddle(withdrawal.destination, 10, 8)}</p>
                {withdrawal.queueError ? (
                  <p className="mt-1 text-xs text-sell">{withdrawal.queueError}</p>
                ) : null}
              </div>
              <Badge tone={statusTone(displayStatus)}>{humanize(displayStatus)}</Badge>
            </div>
            <ol aria-label="Progress" className="grid grid-cols-3 gap-2">
              {STAGES.map((label, index) => (
                <li className="space-y-1.5" key={label}>
                  <span aria-hidden className={cn("block h-1 rounded-full", index < stage ? "bg-ion" : index === stage ? "bg-ion/50" : "bg-white/[0.08]")} />
                  <span className={cn("block text-[0.6875rem]", index <= stage ? "text-pearl/90" : "text-mist/70")}>
                    {label}
                    <span className="sr-only">{index < stage ? " (done)" : index === stage ? " (current)" : ""}</span>
                  </span>
                </li>
              ))}
            </ol>
          </li>
        );
      })}
    </ul>
  );
}

/* ---- Deposit ------------------------------------------------------------- */

function formatDepositAddressError(error: unknown, networkName: string): { summary: string; isConfigurationIssue: boolean } {
  const raw = errorMessage(error);
  const lower = raw.toLowerCase();
  if (lower.includes("hd wallet not configured") || lower.includes("no pre-provisioned ed25519")) {
    return {
      summary: `${networkName} deposit wallets are not initialized yet. An administrator must configure the HD wallet xpub (or address pool for Solana) under Admin → Custody & Ops before addresses can be generated.`,
      isConfigurationIssue: true
    };
  }
  return { summary: raw, isConfigurationIssue: false };
}

export function DepositPanel({ initialAsset }: Readonly<{ initialAsset?: string }>) {
  const { options } = useWalletNetworkOptions();
  const depositOptions = options.filter((o) => o.depositEnabled);
  const assets = Array.from(new Set((depositOptions.length ? depositOptions : options).map((o) => o.asset)));
  const startAsset = assets.includes(initialAsset?.toUpperCase() ?? "") ? initialAsset!.toUpperCase() : assets[0] ?? "BTC";
  const [asset, setAsset] = useState<string>(startAsset);
  const matchingNetworks = (depositOptions.length ? depositOptions : options).filter((o) => o.asset === asset);
  const [selectedNetwork, setSelectedNetwork] = useState<string>(matchingNetworks[0]?.network ?? startAsset);
  const network = matchingNetworks.find((n) => n.network === selectedNetwork) ?? matchingNetworks[0] ?? options[0];

  const queryClient = useQueryClient();
  const query = useQuery({ queryKey: queryKeys.depositAddresses, queryFn: heliumApi.depositAddresses });
  const create = useMutation({
    mutationFn: heliumApi.createDepositAddress,
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: queryKeys.depositAddresses });
    },
    onError: (error) => toast(formatDepositAddressError(error, network.name).summary, "danger")
  });
  const address = (query.data ?? []).find((item) => item.asset === network.asset && item.network === network.network);
  const createFailure = create.isError ? formatDepositAddressError(create.error, network.name) : null;

  return (
    <div className="grid gap-5 lg:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]">
      <Card>
        <CardHeader>
          <CardTitle>Deposit address</CardTitle>
          <CardDescription>Choose the asset and network you are sending.</CardDescription>
        </CardHeader>
        <div className="space-y-5 p-4">
          <SegmentedControl
            className="w-full"
            label="Asset to deposit"
            onChange={(value) => {
              create.reset();
              setAsset(value);
              const nextNets = (depositOptions.length ? depositOptions : options).filter((o) => o.asset === value);
              if (nextNets[0]) setSelectedNetwork(nextNets[0].network);
            }}
            options={assets.map((code) => ({ value: code, label: code }))}
            value={asset}
          />
          {matchingNetworks.length > 1 ? (
            <SegmentedControl
              className="w-full"
              label="Network"
              onChange={(value) => {
                create.reset();
                setSelectedNetwork(value);
              }}
              options={matchingNetworks.map((item) => ({ value: item.network, label: item.name }))}
              value={network.network}
            />
          ) : null}
          {query.isLoading ? (
            <Skeleton className="h-56 w-full rounded-lg" />
          ) : query.isError ? (
            <ErrorState error={query.error} onRetry={() => void query.refetch()} title="Your addresses didn't load" />
          ) : address ? (
            <AddressCard address={address} name={network.name} template={network.explorerTxUrlTemplate} />
          ) : (
            <div className="space-y-3">
              {createFailure ? (
                <Notice
                  title={createFailure.isConfigurationIssue ? "Wallet setup required" : "Could not generate deposit address"}
                  tone={createFailure.isConfigurationIssue ? "warning" : "danger"}
                >
                  {createFailure.summary}
                </Notice>
              ) : null}
              <EmptyState
                action={
                  <Button disabled={create.isPending} onClick={() => create.mutate({ asset: network.asset, network: network.network })}>
                    {create.isPending ? "Creating…" : `Create ${network.asset} address`}
                  </Button>
                }
                detail={`You don't have a ${network.name} deposit address yet. It stays the same for every deposit once created.`}
                title={`No ${network.asset} address yet`}
              />
            </div>
          )}
        </div>
      </Card>

      <div className="space-y-5">
        <Card>
          <CardHeader>
            <CardTitle>Before you send</CardTitle>
          </CardHeader>
          <ul className="space-y-3 p-4 text-sm text-pearl/90">
            <li className="flex gap-3">
              <Check aria-hidden className="mt-0.5 h-4 w-4 shrink-0 text-ion" />
              Send only {network.asset} on the {network.name} network. Other assets or networks sent here can&apos;t be recovered.
            </li>
            <li className="flex gap-3">
              <Check aria-hidden className="mt-0.5 h-4 w-4 shrink-0 text-ion" />
              Your balance is credited after {network.confirmations} network confirmations.
            </li>
            <li className="flex gap-3">
              <Check aria-hidden className="mt-0.5 h-4 w-4 shrink-0 text-ion" />
              Check the first and last characters of the address after you paste it.
            </li>
          </ul>
        </Card>
        <Card>
          <CardHeader>
            <CardTitle>Recent {network.asset} deposits</CardTitle>
          </CardHeader>
          <DepositHistory asset={network.asset} />
        </Card>
      </div>
    </div>
  );
}

function AddressCard({ address, name, template }: Readonly<{ address: DepositAddress; name: string; template?: string | null }>) {
  const { copied, copy } = useCopy();
  const explorer = explorerUrl(address.network, "address", address.address, template);
  return (
    <div className="flex flex-col gap-5 sm:flex-row sm:items-start">
      <div className="mx-auto w-fit shrink-0 rounded-lg bg-white p-2.5 sm:mx-0">
        {/* eslint-disable-next-line @next/next/no-img-element -- data URL from the API */}
        <img alt={`QR code for your ${address.asset} deposit address`} className="h-36 w-36" height={144} src={address.qrCodeDataUrl} width={144} />
      </div>
      <div className="min-w-0 flex-1 space-y-3">
        <div>
          <p className="text-xs text-mist">
            {address.asset} address on {name}
          </p>
          <p className="well mt-1.5 break-all rounded-md px-3 py-2.5 font-mono text-[0.8125rem] leading-relaxed text-pearl">{address.address}</p>
        </div>
        {address.memo ? (
          <MetricRow emphasis label="Memo (required)" value={<span className="font-mono">{address.memo}</span>} />
        ) : null}
        <div className="flex flex-wrap gap-2">
          <Button onClick={() => void copy(address.address, "address")} size="sm">
            {copied === "address" ? <Check aria-hidden /> : <Copy aria-hidden />}
            {copied === "address" ? "Copied" : "Copy address"}
          </Button>
          <Button onClick={() => void copy(address.paymentUri, "uri")} size="sm" variant="secondary">
            {copied === "uri" ? "Copied" : "Copy payment link"}
          </Button>
          {explorer ? (
            <a className="inline-flex h-8 items-center gap-1.5 px-2 text-xs font-medium text-mist hover:text-pearl" href={explorer} rel="noreferrer" target="_blank">
              Explorer
              <ExternalLink aria-hidden className="h-3.5 w-3.5" />
              <span className="sr-only">(opens in a new tab)</span>
            </a>
          ) : null}
        </div>
        <span aria-live="polite" className="sr-only">
          {copied ? "Copied to clipboard" : ""}
        </span>
      </div>
    </div>
  );
}

/* ---- Withdraw ------------------------------------------------------------ */

type WithdrawErrors = Partial<Record<"amount" | "destination", string>>;

export function WithdrawalForm({ initialAsset }: Readonly<{ initialAsset?: string }>) {
  const queryClient = useQueryClient();
  const { options } = useWalletNetworkOptions();
  const withdrawOptions = options.filter((o) => o.withdrawalEnabled);
  const assets = Array.from(new Set((withdrawOptions.length ? withdrawOptions : options).map((o) => o.asset)));
  const startAsset = assets.includes(initialAsset?.toUpperCase() ?? "") ? initialAsset!.toUpperCase() : assets[0] ?? "BTC";
  const [asset, setAsset] = useState<string>(startAsset);
  const matchingNetworks = (withdrawOptions.length ? withdrawOptions : options).filter((o) => o.asset === asset);
  const [selectedNetwork, setSelectedNetwork] = useState<string>(matchingNetworks[0]?.network ?? startAsset);
  const network = matchingNetworks.find((n) => n.network === selectedNetwork) ?? matchingNetworks[0] ?? options[0];

  const [amount, setAmount] = useState("");
  const [destination, setDestination] = useState("");
  const [memo, setMemo] = useState("");
  const [touched, setTouched] = useState(false);
  const [requested, setRequested] = useState<WithdrawalView | null>(null);
  const balances = useQuery({ queryKey: queryKeys.balances, queryFn: heliumApi.balances });
  const whitelist = useQuery({ queryKey: queryKeys.walletWhitelist, queryFn: heliumApi.whitelist });
  const available = balances.data?.find((balance) => balance.asset === asset)?.available ?? 0;
  const maxWithdrawable = Math.max(0, available - network.fee);

  const errors: WithdrawErrors = {};
  const parsed = Number(amount);
  if (!amount.trim()) errors.amount = "Enter an amount.";
  else if (!/^\d+(\.\d+)?$/.test(amount.trim()) || parsed <= 0) errors.amount = "Enter a positive number.";
  else if ((amount.split(".")[1]?.length ?? 0) > network.decimals) errors.amount = `Use up to ${network.decimals} decimal places.`;
  else if (parsed < network.minWithdrawal) errors.amount = `Minimum withdrawal is ${formatAmount(network.minWithdrawal)} ${asset}.`;
  else if (balances.data && parsed + network.fee > available + 1e-12) errors.amount = `Available after ${formatAmount(network.fee)} ${asset} fee is ${formatAmount(maxWithdrawable)} ${asset}.`;
  if (!destination.trim()) errors.destination = "Paste the address you are sending to.";
  else if (!network.addressPattern.test(destination.trim())) errors.destination = `This doesn't look like a ${network.name} address.`;
  const valid = !errors.amount && !errors.destination;

  const mutation = useMutation({
    mutationFn: () =>
      heliumApi.requestWithdrawal({
        clientRequestId: crypto.randomUUID(),
        asset,
        network: network.network,
        destination: destination.trim(),
        memo: memo.trim() ? memo.trim() : undefined,
        amount: amount.trim()
      }),
    onSuccess: (view) => {
      setRequested(view);
      void queryClient.invalidateQueries({ queryKey: queryKeys.withdrawals });
      void queryClient.invalidateQueries({ queryKey: queryKeys.balances });
    }
  });

  if (requested) {
    return (
      <WithdrawalRequested
        onDone={() => {
          setRequested(null);
          setAmount("");
          setDestination("");
          setMemo("");
          setTouched(false);
          mutation.reset();
        }}
        view={requested}
      />
    );
  }

  return (
    <div className="space-y-5">
      <Card>
        <CardHeader>
          <CardTitle>Send crypto</CardTitle>
          <CardDescription>Choose an asset and destination network carefully before submitting.</CardDescription>
        </CardHeader>
        <form
          className="space-y-5 p-4"
          noValidate
          onSubmit={(event) => {
            event.preventDefault();
            setTouched(true);
            if (valid) mutation.mutate();
          }}
        >
          <SegmentedControl
            className="w-full"
            label="Asset to withdraw"
            onChange={(value) => {
              setAsset(value);
              const nextNets = (withdrawOptions.length ? withdrawOptions : options).filter((o) => o.asset === value);
              if (nextNets[0]) setSelectedNetwork(nextNets[0].network);
              setDestination("");
              mutation.reset();
            }}
            options={assets.map((code) => ({ value: code, label: code }))}
            value={asset}
          />
          {matchingNetworks.length > 1 ? (
            <SegmentedControl
              className="w-full"
              label="Withdrawal network"
              onChange={(value) => {
                setSelectedNetwork(value);
                setDestination("");
              }}
              options={matchingNetworks.map((item) => ({ value: item.network, label: item.name }))}
              value={network.network}
            />
          ) : null}
          <Field error={touched ? errors.destination : undefined} hint={`${network.name} network`} htmlFor="withdraw-destination" label="Destination address">
            <Input
              aria-invalid={touched && Boolean(errors.destination)}
              autoComplete="off"
              className="font-mono text-[0.8125rem]"
              id="withdraw-destination"
              onChange={(event) => setDestination(event.target.value)}
              placeholder={`${network.name} address`}
              spellCheck={false}
              value={destination}
            />
          </Field>
          {whitelist.data?.entries.length ? (
            <div className="flex flex-wrap gap-1.5">
              {whitelist.data.entries
                .filter((e) => e.network === network.network && e.active)
                .map((e) => (
                  <button
                    className="rounded border border-border bg-white/[0.03] px-2 py-1 text-xs text-pearl/90 hover:border-ion"
                    key={e.id}
                    onClick={() => {
                      setDestination(e.address);
                      setMemo(e.memo ?? "");
                    }}
                    type="button"
                  >
                    {e.label || truncateMiddle(e.address, 6, 4)}
                  </button>
                ))}
            </div>
          ) : null}
          <Field htmlFor="withdraw-memo" label="Destination memo / tag (optional)">
            <Input
              autoComplete="off"
              className="font-mono text-[0.8125rem]"
              id="withdraw-memo"
              onChange={(event) => setMemo(event.target.value)}
              placeholder="Optional memo or note"
              value={memo}
            />
          </Field>
          <Field
            error={touched ? errors.amount : undefined}
            hint={
              <span className="flex justify-between gap-3">
                <span>
                  Max sendable <span className="num text-pearl/90">{balances.isLoading ? "…" : `${formatAmount(maxWithdrawable)} ${asset}`}</span> · Min {formatAmount(network.minWithdrawal)} · Fee {formatAmount(network.fee)} {asset}
                </span>
                <button
                  className="font-medium text-ion hover:underline disabled:opacity-50"
                  disabled={maxWithdrawable <= 0}
                  onClick={() => setAmount(maxWithdrawable.toFixed(Math.min(8, network.decimals)).replace(/\.?0+$/, ""))}
                  type="button"
                >
                  Use max
                </button>
              </span>
            }
            htmlFor="withdraw-amount"
            label="Amount"
          >
            <AmountInput id="withdraw-amount" invalid={touched && Boolean(errors.amount)} onChange={(event) => setAmount(event.target.value)} placeholder="0.00" unit={asset} value={amount} />
          </Field>
          <Notice tone="info">
            After you continue we email you a 15-minute confirmation link. Open it and enter your authenticator code to release the withdrawal. Quoted network fee: {formatAmount(network.fee)} {asset}.
          </Notice>
          {mutation.isError ? <Notice tone="danger">{errorMessage(mutation.error)}</Notice> : null}
          <Button className="w-full" disabled={mutation.isPending || (touched && !valid)} size="lg" type="submit">
            {mutation.isPending ? "Requesting…" : `Withdraw ${asset}`}
          </Button>
        </form>
      </Card>
      <WhitelistSummaryCard asset={asset} network={network.network} />
    </div>
  );
}

function WhitelistSummaryCard({ asset, network }: Readonly<{ asset: string; network: string }>) {
  const queryClient = useQueryClient();
  const query = useQuery({ queryKey: queryKeys.walletWhitelist, queryFn: heliumApi.whitelist });
  const [address, setAddress] = useState("");
  const [label, setLabel] = useState("");
  const [totpCode, setTotpCode] = useState("");
  const add = useMutation({
    mutationFn: () =>
      heliumApi.addWhitelistEntry({
        asset,
        network,
        address: address.trim(),
        label: label.trim() || undefined,
        totpCode: totpCode.trim() || undefined
      }),
    onSuccess: () => {
      toast("Address added to withdrawal allowlist", "success");
      setAddress("");
      setLabel("");
      setTotpCode("");
      void queryClient.invalidateQueries({ queryKey: queryKeys.walletWhitelist });
    },
    onError: (err) => toast(errorMessage(err), "danger")
  });
  const toggle = useMutation({
    mutationFn: (enforced: boolean) =>
      heliumApi.setWhitelistEnforcement({ enforced, totpCode: totpCode.trim() || undefined }),
    onSuccess: () => {
      toast("Allowlist enforcement updated", "success");
      void queryClient.invalidateQueries({ queryKey: queryKeys.walletWhitelist });
    },
    onError: (err) => toast(errorMessage(err), "danger")
  });
  const remove = useMutation({
    mutationFn: heliumApi.removeWhitelistEntry,
    onSuccess: () => {
      toast("Allowlist address removed", "success");
      void queryClient.invalidateQueries({ queryKey: queryKeys.walletWhitelist });
    },
    onError: (err) => toast(errorMessage(err), "danger")
  });
  const data = query.data;
  if (!data) return null;
  return (
    <Card>
      <CardHeader
        actions={
          <Button
            disabled={toggle.isPending}
            onClick={() => toggle.mutate(!data.enforced)}
            size="sm"
            variant="secondary"
          >
            {data.enforced ? "Enforced" : "Enable allowlist"}
          </Button>
        }
      >
        <CardTitle>Withdrawal allowlist</CardTitle>
        <CardDescription>
          {data.enforced ? "Withdrawals are restricted to verified allowlist entries." : "Optional security lock with 24h cooldown for new addresses."}
        </CardDescription>
      </CardHeader>
      <div className="space-y-3 p-4">
        <div className="grid gap-2 sm:grid-cols-3">
          <Input onChange={(e) => setAddress(e.target.value)} placeholder={`${network} address`} value={address} />
          <Input onChange={(e) => setLabel(e.target.value)} placeholder="Label (e.g. Ledger)" value={label} />
          <div className="flex gap-2">
            <Input maxLength={6} onChange={(e) => setTotpCode(e.target.value.replace(/\D/g, ""))} placeholder="TOTP if 2FA on" value={totpCode} />
            <Button disabled={!address.trim() || add.isPending} onClick={() => add.mutate()} size="sm" type="button">
              Add
            </Button>
          </div>
        </div>
        {data.entries.length ? (
          <ul className="divide-y divide-border/50 text-xs">
            {data.entries.map((entry) => (
              <li className="flex items-center justify-between gap-2 py-2" key={entry.id}>
                <span className="min-w-0">
                  <span className="font-medium text-pearl">{entry.label || entry.network}</span>{" "}
                  <span className="font-mono text-mist">{truncateMiddle(entry.address, 10, 6)}</span>{" "}
                  <Badge tone={entry.active ? "success" : "warning"}>{entry.active ? "Active" : "Cooldown"}</Badge>
                </span>
                <Button disabled={remove.isPending} onClick={() => remove.mutate(entry.id)} size="sm" variant="ghost">
                  Remove
                </Button>
              </li>
            ))}
          </ul>
        ) : null}
      </div>
    </Card>
  );
}

function WithdrawalRequested({ view, onDone }: Readonly<{ view: WithdrawalView; onDone: () => void }>) {
  const resend = useMutation({
    mutationFn: () => heliumApi.resendWithdrawalEmail(view.withdrawalId),
    onSuccess: () => toast("We sent a new confirmation email", "success"),
    onError: (error) => toast(errorMessage(error), "danger")
  });
  return (
    <Card>
      <div className="flex flex-col items-center px-6 py-10 text-center">
        <span className="grid h-12 w-12 place-items-center rounded-full border border-ion/30 bg-ion/10 text-ion">
          <MailCheck aria-hidden className="h-5 w-5" />
        </span>
        <h2 className="mt-4 text-title-lg text-pearl">Check your email</h2>
        <p className="mt-2 max-w-sm text-sm text-mist text-pretty">
          We sent a link to confirm your withdrawal of{" "}
          <span className="num text-pearl">
            {formatAmount(view.amount)} {view.assetCode}
          </span>
          . Nothing is sent until you open it and enter your authenticator code. The link expires in 15 minutes.
        </p>
        <div className="mt-6 flex flex-wrap justify-center gap-2">
          <Button disabled={resend.isPending} onClick={() => resend.mutate()} variant="secondary">
            {resend.isPending ? "Sending…" : "Resend email"}
          </Button>
          <Button onClick={onDone} variant="ghost">
            Make another withdrawal
          </Button>
        </div>
      </div>
    </Card>
  );
}
