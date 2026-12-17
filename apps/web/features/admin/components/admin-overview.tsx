"use client";

import { Badge, statusTone } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Dialog } from "@/components/ui/dialog";
import { Field, Textarea } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { Search } from "@/components/ui/search";
import { MetricRow, Stat } from "@/components/ui/stat";
import { EmptyState, ErrorState, LoadingState } from "@/components/ui/state";
import { DataTable } from "@/components/ui/table";
import { Tabs } from "@/components/ui/tabs";
import { toast } from "@/components/ui/toast";
import { Tooltip } from "@/components/ui/tooltip";
import { pairLabel } from "@/features/market-data/hooks";
import { WalletCustodySetupPanel } from "./wallet-custody-setup";
import { heliumApi } from "@/lib/api/client";
import { errorMessage } from "@/lib/api/errors";
import type {
  AdminAuditRecord,
  AdminBroadcastView,
  AdminCustodyKeyView,
  AdminIncidentView,
  AdminMarketControl,
  AdminRpcHealthView,
  SessionUser,
  WithdrawalRecord
} from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { formatAmount, humanize, shortDate, truncateMiddle } from "@/lib/utils/format";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useMemo, useState } from "react";

export function AdminOverview() {
  const usersQuery = useQuery({ queryKey: queryKeys.adminUsers, queryFn: heliumApi.adminUsers });
  const withdrawalsQuery = useQuery({ queryKey: queryKeys.adminPendingWithdrawals, queryFn: heliumApi.adminPendingWithdrawals, refetchInterval: 30_000 });
  const marketsQuery = useQuery({ queryKey: queryKeys.adminMarketControls, queryFn: heliumApi.adminMarkets });
  const auditQuery = useQuery({ queryKey: queryKeys.adminAudit, queryFn: heliumApi.adminAudit });
  const custodyKeysQuery = useQuery({ queryKey: queryKeys.adminCustodyKeys, queryFn: heliumApi.adminCustodyKeys });
  const broadcastsQuery = useQuery({ queryKey: queryKeys.adminBroadcasts, queryFn: heliumApi.adminBroadcasts });
  const stuckQuery = useQuery({ queryKey: queryKeys.adminStuckBroadcasts, queryFn: heliumApi.adminStuckBroadcasts });
  const rpcHealthQuery = useQuery({ queryKey: queryKeys.adminRpcHealth, queryFn: heliumApi.adminRpcHealth });
  const incidentsQuery = useQuery({ queryKey: queryKeys.adminBlockchainIncidents, queryFn: heliumApi.adminBlockchainIncidents });
  const openIncidents = incidentsQuery.data ?? [];

  const pending = withdrawalsQuery.data ?? [];
  const markets = marketsQuery.data ?? [];
  const live = markets.filter((market) => market.enabled && !market.halted).length;
  const halted = markets.filter((market) => market.halted).length;

  return (
    <div className="space-y-5">
      <section className="panel grid grid-cols-2 gap-5 rounded-lg p-5 lg:grid-cols-4">
        <Stat
          detail="Awaiting a decision"
          label="Withdrawals to review"
          value={withdrawalsQuery.isLoading ? "…" : <span className={pending.length ? "text-warning" : undefined}>{pending.length}</span>}
        />
        <Stat detail={usersQuery.data ? `${usersQuery.data.filter((user) => !user.emailVerified).length} not verified` : undefined} label="Accounts" value={usersQuery.isLoading ? "…" : (usersQuery.data?.length ?? "—")} />
        <Stat detail={`of ${markets.length} listed`} label="Markets trading" value={marketsQuery.isLoading ? "…" : live} />
        <Stat
          detail="Trading paused"
          label="Halted markets"
          value={marketsQuery.isLoading ? "…" : <span className={halted ? "text-sell" : undefined}>{halted}</span>}
        />
      </section>

      <Tabs
        label="Admin sections"
        tabs={[
          {
            value: "withdrawals",
            label: "Withdrawals",
            badge: pending.length ? <Badge tone="warning">{pending.length}</Badge> : null,
            content: <WithdrawalQueue query={withdrawalsQuery} users={usersQuery.data ?? []} />
          },
          { value: "users", label: "Users", content: <UsersPanel query={usersQuery} /> },
          { value: "markets", label: "Markets", content: <MarketsPanel error={marketsQuery.error} loading={marketsQuery.isLoading} markets={markets} onRetry={() => void marketsQuery.refetch()} /> },
          {
            value: "custody",
            label: "Custody & Ops",
            badge: openIncidents.length ? <Badge tone="danger">{openIncidents.length}</Badge> : null,
            content: (
              <CustodyOpsPanel
                broadcastsQuery={broadcastsQuery}
                custodyKeysQuery={custodyKeysQuery}
                incidentsQuery={incidentsQuery}
                rpcHealthQuery={rpcHealthQuery}
                stuckQuery={stuckQuery}
              />
            )
          },
          { value: "audit", label: "Audit log", content: <AuditPanel query={auditQuery} /> }
        ]}
      />
    </div>
  );
}

/* ---- Withdrawals --------------------------------------------------------- */

type Decision = { kind: "approve" | "reject"; withdrawal: WithdrawalRecord };

function WithdrawalQueue({ query, users }: Readonly<{ query: ReturnType<typeof useQuery<WithdrawalRecord[]>>; users: SessionUser[] }>) {
  const queryClient = useQueryClient();
  const [decision, setDecision] = useState<Decision | null>(null);
  const [reason, setReason] = useState("");
  const [touched, setTouched] = useState(false);
  const emailOf = useMemo(() => new Map(users.map((user) => [user.id, user.email])), [users]);
  const act = useMutation({
    mutationFn: (current: Decision) =>
      current.kind === "approve" ? heliumApi.approveWithdrawal(current.withdrawal.id) : heliumApi.rejectWithdrawal(current.withdrawal.id, reason.trim()),
    onSuccess: (_, current) => {
      toast(current.kind === "approve" ? "Withdrawal approved" : "Withdrawal rejected", "success");
      close();
      void queryClient.invalidateQueries({ queryKey: queryKeys.adminPendingWithdrawals });
      void queryClient.invalidateQueries({ queryKey: queryKeys.adminAudit });
    }
  });

  const close = () => {
    setDecision(null);
    setReason("");
    setTouched(false);
    act.reset();
  };

  const reasonError = reason.trim().length < 5 ? "Explain the decision in a few words. The customer sees this reason." : undefined;
  const rows = [...(query.data ?? [])].sort((left, right) => Date.parse(left.createdAt) - Date.parse(right.createdAt));

  return (
    <Card>
      <CardHeader>
        <CardTitle>Withdrawals waiting for review</CardTitle>
        <CardDescription>Oldest first. Approved withdrawals go on to signing and broadcast.</CardDescription>
      </CardHeader>
      {query.isLoading ? (
        <LoadingState className="border-0 bg-transparent shadow-none" label="Loading withdrawals" rows={2} />
      ) : query.isError ? (
        <div className="p-4">
          <ErrorState error={query.error} onRetry={() => void query.refetch()} title="The review queue didn't load" />
        </div>
      ) : !rows.length ? (
        <EmptyState detail="New requests appear here as customers confirm them." framed={false} title="Nothing to review" />
      ) : (
        <DataTable
          caption="Withdrawals waiting for review"
          columns={["Requested", "Customer", "Asset", { label: "Amount", align: "right" }, "To", "Status", { label: <span className="sr-only">Decision</span>, align: "right" }]}
          framed={false}
          minWidth={880}
          rowKey={(index) => rows[index].id}
          rows={rows.map((withdrawal) => [
            <span className="text-mist" key="date">
              {shortDate(withdrawal.createdAt)}
            </span>,
            emailOf.get(withdrawal.userId) ?? <span className="font-mono text-xs">{truncateMiddle(withdrawal.userId, 8, 4)}</span>,
            `${withdrawal.asset} · ${withdrawal.network}`,
            <span className="font-medium text-pearl" key="amount">
              {formatAmount(withdrawal.amount)}
            </span>,
            <Tooltip key="to" label={<span className="font-mono">{withdrawal.destination}</span>}>
              <span className="font-mono text-xs" tabIndex={0}>
                {truncateMiddle(withdrawal.destination, 8, 6)}
              </span>
            </Tooltip>,
            <Badge key="status" tone={statusTone(withdrawal.queueStatus ?? withdrawal.status)}>
              {humanize(withdrawal.queueStatus && withdrawal.status === "APPROVED" ? withdrawal.queueStatus : withdrawal.status)}
            </Badge>,
            <span className="inline-flex gap-1.5" key="actions">
              <Button disabled={withdrawal.status !== "REQUESTED"} onClick={() => setDecision({ kind: "reject", withdrawal })} size="sm" variant="ghost">
                Reject
              </Button>
              <Button disabled={withdrawal.status !== "REQUESTED"} onClick={() => setDecision({ kind: "approve", withdrawal })} size="sm" variant="secondary">
                Approve
              </Button>
            </span>
          ])}
        />
      )}

      <Dialog
        description={decision?.kind === "approve" ? "The funds go on to signing and are then sent. Check the destination first." : "The funds go back to the customer's available balance."}
        onClose={close}
        open={Boolean(decision)}
        size="md"
        title={decision?.kind === "approve" ? "Approve this withdrawal?" : "Reject this withdrawal?"}
      >
        {decision ? (
          <form
            className="space-y-4"
            noValidate
            onSubmit={(event) => {
              event.preventDefault();
              setTouched(true);
              if (decision.kind === "reject" && reasonError) return;
              act.mutate(decision);
            }}
          >
            <div className="well rounded-md px-4 py-3">
              <MetricRow emphasis label="Amount" value={`${formatAmount(decision.withdrawal.amount)} ${decision.withdrawal.asset}`} />
              <MetricRow label="Network" value={decision.withdrawal.network} />
              <MetricRow label="Customer" value={emailOf.get(decision.withdrawal.userId) ?? truncateMiddle(decision.withdrawal.userId, 8, 4)} />
              <div className="pt-1 text-sm">
                <span className="text-mist">To</span>
                <p className="mt-1 break-all font-mono text-xs text-pearl">{decision.withdrawal.destination}</p>
              </div>
            </div>
            {decision.kind === "reject" ? (
              <Field error={touched ? reasonError : undefined} htmlFor="reject-reason" label="Reason">
                <Textarea
                  aria-invalid={touched && Boolean(reasonError)}
                  autoFocus
                  id="reject-reason"
                  onChange={(event) => setReason(event.target.value)}
                  placeholder="For example: destination is on a sanctions list"
                  value={reason}
                />
              </Field>
            ) : null}
            {act.isError ? <Notice tone="danger">{errorMessage(act.error)}</Notice> : null}
            <div className="flex justify-end gap-2">
              <Button onClick={close} variant="ghost">
                Cancel
              </Button>
              <Button disabled={act.isPending} type="submit" variant={decision.kind === "approve" ? "primary" : "danger"}>
                {act.isPending ? "Saving…" : decision.kind === "approve" ? "Approve withdrawal" : "Reject withdrawal"}
              </Button>
            </div>
          </form>
        ) : null}
      </Dialog>
    </Card>
  );
}

/* ---- Users --------------------------------------------------------------- */

function UsersPanel({ query }: Readonly<{ query: ReturnType<typeof useQuery<SessionUser[]>> }>) {
  const [search, setSearch] = useState("");
  const users = (query.data ?? []).filter((user) =>
    `${user.email} ${user.displayName} ${user.status} ${user.roles.join(" ")}`.toLowerCase().includes(search.trim().toLowerCase())
  );
  return (
    <Card>
      <CardHeader actions={<Search aria-label="Search accounts" className="w-56" onChange={(event) => setSearch(event.target.value)} placeholder="Search accounts" value={search} />}>
        <CardTitle>Accounts</CardTitle>
      </CardHeader>
      {query.isLoading ? (
        <LoadingState className="border-0 bg-transparent shadow-none" label="Loading accounts" rows={3} />
      ) : query.isError ? (
        <div className="p-4">
          <ErrorState error={query.error} onRetry={() => void query.refetch()} title="Accounts didn't load" />
        </div>
      ) : !users.length ? (
        <EmptyState detail={search ? "No account matches that search." : "Accounts appear here once people sign up."} framed={false} title="No accounts found" />
      ) : (
        <DataTable
          caption="Accounts"
          columns={["Email", "Name", "Status", "Two-step", "Roles", "Joined"]}
          framed={false}
          minWidth={820}
          rowKey={(index) => users[index].id}
          rows={users.map((user) => [
            <span className="font-medium text-pearl" key="email">
              {user.email}
            </span>,
            user.displayName || <span className="text-mist">—</span>,
            <Badge key="status" tone={statusTone(user.status)}>
              {humanize(user.status)}
            </Badge>,
            user.mfaEnabled ? "On" : <span className="text-mist">Off</span>,
            user.roles.filter((role) => role !== "USER").map(humanize).join(", ") || <span className="text-mist">Customer</span>,
            <span className="text-mist" key="joined">
              {shortDate(user.createdAt)}
            </span>
          ])}
        />
      )}
    </Card>
  );
}

/* ---- Markets ------------------------------------------------------------- */

function feePercent(rate: number) {
  return `${(rate * 100).toFixed(3).replace(/0+$/, "").replace(/\.$/, "")}%`;
}

function MarketsPanel({ markets, loading, error, onRetry }: Readonly<{ markets: AdminMarketControl[]; loading: boolean; error: unknown; onRetry: () => void }>) {
  return (
    <Card>
      <CardHeader>
        <CardTitle>Markets</CardTitle>
        <CardDescription>Trading status and fees for each listed pair.</CardDescription>
      </CardHeader>
      {loading ? (
        <LoadingState className="border-0 bg-transparent shadow-none" label="Loading markets" rows={3} />
      ) : error ? (
        <div className="p-4">
          <ErrorState error={error} onRetry={onRetry} title="Markets didn't load" />
        </div>
      ) : !markets.length ? (
        <EmptyState framed={false} title="No markets listed" />
      ) : (
        <DataTable
          caption="Markets"
          columns={["Market", "Status", { label: "Maker fee", align: "right" }, { label: "Taker fee", align: "right" }]}
          framed={false}
          minWidth={520}
          rowKey={(index) => markets[index].symbol}
          rows={markets.map((market) => {
            const state = market.halted ? "HALTED" : market.enabled ? "LIVE" : "DISABLED";
            return [
              <span className="font-medium text-pearl" key="symbol">
                {pairLabel(market.symbol)}
              </span>,
              <Badge dot key="state" tone={statusTone(state)}>
                {market.halted ? "Halted" : market.enabled ? "Trading" : "Disabled"}
              </Badge>,
              feePercent(market.makerFeeRate),
              feePercent(market.takerFeeRate)
            ];
          })}
        />
      )}
    </Card>
  );
}

/* ---- Audit --------------------------------------------------------------- */

function AuditPanel({ query }: Readonly<{ query: ReturnType<typeof useQuery<AdminAuditRecord[]>> }>) {
  const [search, setSearch] = useState("");
  const records = (query.data ?? [])
    .filter((record) => `${record.action} ${record.target} ${record.details} ${record.actorId}`.toLowerCase().includes(search.trim().toLowerCase()))
    .sort((left, right) => Date.parse(right.occurredAt) - Date.parse(left.occurredAt));
  return (
    <Card>
      <CardHeader actions={<Search aria-label="Search the audit log" className="w-56" onChange={(event) => setSearch(event.target.value)} placeholder="Search the log" value={search} />}>
        <CardTitle>Audit log</CardTitle>
        <CardDescription>Every administrative action, newest first.</CardDescription>
      </CardHeader>
      {query.isLoading ? (
        <LoadingState className="border-0 bg-transparent shadow-none" label="Loading the audit log" rows={3} />
      ) : query.isError ? (
        <div className="p-4">
          <ErrorState error={query.error} onRetry={() => void query.refetch()} title="The audit log didn't load" />
        </div>
      ) : !records.length ? (
        <EmptyState framed={false} title={search ? "No entries match that search" : "No entries yet"} />
      ) : (
        <DataTable
          caption="Audit log"
          columns={["Time", "Action", "Target", "Details", "By"]}
          framed={false}
          minWidth={860}
          rowKey={(index) => records[index].id}
          rows={records.map((record) => [
            <span className="text-mist" key="time">
              {shortDate(record.occurredAt)}
            </span>,
            <span className="font-medium text-pearl" key="action">
              {humanize(record.action)}
            </span>,
            <span className="font-mono text-xs" key="target">
              {record.target}
            </span>,
            <span className="block max-w-sm truncate" key="details" title={record.details}>
              {record.details}
            </span>,
            <span className="font-mono text-xs text-mist" key="actor">
              {truncateMiddle(record.actorId, 8, 4)}
            </span>
          ])}
        />
      )}
    </Card>
  );
}

/* ---- Custody & Blockchain Ops -------------------------------------------- */

function CustodyOpsPanel({
  custodyKeysQuery,
  broadcastsQuery,
  stuckQuery,
  rpcHealthQuery,
  incidentsQuery
}: Readonly<{
  custodyKeysQuery: ReturnType<typeof useQuery<AdminCustodyKeyView[]>>;
  broadcastsQuery: ReturnType<typeof useQuery<AdminBroadcastView[]>>;
  stuckQuery: ReturnType<typeof useQuery<AdminBroadcastView[]>>;
  rpcHealthQuery: ReturnType<typeof useQuery<AdminRpcHealthView>>;
  incidentsQuery: ReturnType<typeof useQuery<AdminIncidentView[]>>;
}>) {
  const queryClient = useQueryClient();
  const resolveIncident = useMutation({
    mutationFn: ({ id, notes }: { id: string; notes: string }) => heliumApi.adminResolveBlockchainIncident(id, notes),
    onSuccess: () => {
      toast("Blockchain incident resolved", "success");
      void queryClient.invalidateQueries({ queryKey: queryKeys.adminBlockchainIncidents });
    },
    onError: (err) => toast(errorMessage(err), "danger")
  });
  const rpc = rpcHealthQuery.data;
  const keys = custodyKeysQuery.data ?? [];
  const broadcasts = broadcastsQuery.data ?? [];
  const stuck = stuckQuery.data ?? [];
  const incidents = incidentsQuery.data ?? [];

  return (
    <div className="space-y-5">
      <section className="panel grid grid-cols-2 gap-5 rounded-lg p-5 lg:grid-cols-4">
        <Stat label="RPC Status" value={rpc ? <Badge tone={statusTone(rpc.overallState)}>{humanize(rpc.overallState)}</Badge> : "…"} />
        <Stat detail={rpc ? `${rpc.degradedProviders} degraded, ${rpc.unavailableProviders} down` : undefined} label="Healthy RPC Nodes" value={rpc?.healthyProviders ?? "—"} />
        <Stat label="Active Custody Keys" value={keys.filter((k) => k.status === "ACTIVE").length} />
        <Stat label="Stuck Broadcasts" value={<span className={stuck.length ? "text-warning" : undefined}>{stuck.length}</span>} />
      </section>

      <WalletCustodySetupPanel existingKeys={keys} />

      <Card>
        <CardHeader>
          <CardTitle>Custody Keys</CardTitle>
          <CardDescription>Configured HSM/KMS/Vault signing keys per asset.</CardDescription>
        </CardHeader>
        {!keys.length ? (
          <EmptyState framed={false} title="No custody keys registered" />
        ) : (
          <DataTable
            caption="Custody keys"
            columns={["Asset", "Alias", "Version", "Provider", "Algorithm", "Status"]}
            framed={false}
            minWidth={720}
            rowKey={(i) => `${keys[i].assetCode}-${keys[i].keyAlias}-${keys[i].keyVersion}`}
            rows={keys.map((k) => [
              k.assetCode,
              <span className="font-mono text-xs" key="alias">{k.keyAlias}</span>,
              k.keyVersion,
              k.provider,
              k.algorithm,
              <Badge key="st" tone={statusTone(k.status)}>{k.status}</Badge>
            ])}
          />
        )}
      </Card>

      <Card>
        <CardHeader>
          <CardTitle>Blockchain Incidents</CardTitle>
          <CardDescription>Open consensus disagreements or deep reorg alerts.</CardDescription>
        </CardHeader>
        {!incidents.length ? (
          <EmptyState framed={false} title="No open blockchain incidents" />
        ) : (
          <DataTable
            caption="Incidents"
            columns={["Detected", "Network", "Type", "Transaction", "Status", { label: "Action", align: "right" }]}
            framed={false}
            minWidth={760}
            rowKey={(i) => incidents[i].id}
            rows={incidents.map((inc) => [
              shortDate(inc.detectedAt),
              inc.network,
              humanize(inc.incidentType),
              <span className="font-mono text-xs" key="tx">{truncateMiddle(inc.transactionId, 10, 8)}</span>,
              <Badge key="st" tone={statusTone(inc.status)}>{inc.status}</Badge>,
              <Button
                disabled={resolveIncident.isPending || inc.status === "RESOLVED"}
                key="act"
                onClick={() => resolveIncident.mutate({ id: inc.id, notes: "Verified and cleared via Admin Ops" })}
                size="sm"
                variant="secondary"
              >
                Resolve
              </Button>
            ])}
          />
        )}
      </Card>

      <Card>
        <CardHeader>
          <CardTitle>Recent Broadcasts</CardTitle>
          <CardDescription>On-chain withdrawal broadcast attempts and fee paid.</CardDescription>
        </CardHeader>
        {!broadcasts.length ? (
          <EmptyState framed={false} title="No broadcasts recorded" />
        ) : (
          <DataTable
            caption="Recent broadcasts"
            columns={["Created", "Asset", "Network", "Tx Hash", { label: "Fee", align: "right" }, "Status"]}
            framed={false}
            minWidth={760}
            rowKey={(i) => broadcasts[i].id}
            rows={broadcasts.slice(0, 25).map((b) => [
              shortDate(b.createdAt),
              b.assetCode,
              b.networkCode,
              <span className="font-mono text-xs" key="tx">{b.txHash ? truncateMiddle(b.txHash, 10, 8) : "—"}</span>,
              b.feePaid == null ? "—" : formatAmount(b.feePaid),
              <Tooltip key="st" label={b.errorReason ?? b.status}>
                <Badge tone={statusTone(b.status)}>{b.status}</Badge>
              </Tooltip>
            ])}
          />
        )}
      </Card>
    </div>
  );
}
