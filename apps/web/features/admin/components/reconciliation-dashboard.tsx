"use client";

import { Badge, statusTone } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Search } from "@/components/ui/search";
import { Select } from "@/components/ui/select";
import { Stat } from "@/components/ui/stat";
import { EmptyState, ErrorState, LoadingState } from "@/components/ui/state";
import { DataTable } from "@/components/ui/table";
import { toast } from "@/components/ui/toast";
import { heliumApi } from "@/lib/api/client";
import { errorMessage } from "@/lib/api/errors";
import type { ReconciliationDiscrepancy, ReconciliationReport } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { cn } from "@/lib/utils/cn";
import { formatAmount, humanize, shortDate } from "@/lib/utils/format";
import { useMutation, useQuery } from "@tanstack/react-query";
import { Download } from "lucide-react";
import { useMemo, useState } from "react";

export function ReconciliationDashboard() {
  const [status, setStatus] = useState("ALL");
  const [search, setSearch] = useState("");
  const reportsQuery = useQuery({ queryKey: queryKeys.reconciliationReports, queryFn: heliumApi.reconciliationReports });
  const discrepanciesQuery = useQuery({ queryKey: queryKeys.reconciliationDiscrepancies, queryFn: heliumApi.reconciliationDiscrepancies });
  const exportCsv = useMutation({
    mutationFn: heliumApi.exportReconciliationCsv,
    onSuccess: (csv) => {
      const url = URL.createObjectURL(new Blob([csv], { type: "text/csv;charset=utf-8" }));
      const link = document.createElement("a");
      link.href = url;
      link.download = `helium-reconciliation-${new Date().toISOString().slice(0, 10)}.csv`;
      link.click();
      URL.revokeObjectURL(url);
    },
    onError: (error) => toast(`The export failed: ${errorMessage(error)}`, "danger")
  });

  const reports = useMemo(() => [...(reportsQuery.data ?? [])].sort((left, right) => Date.parse(right.createdAt) - Date.parse(left.createdAt)), [reportsQuery.data]);
  const discrepancies = discrepanciesQuery.data ?? [];
  const statuses = useMemo(() => [...new Set(reports.map((report) => report.status))], [reports]);
  const filtered = reports.filter(
    (report) => (status === "ALL" || report.status === status) && `${report.type} ${report.scope} ${report.status}`.toLowerCase().includes(search.trim().toLowerCase())
  );
  const latest = reports[0];
  const withDifference = reports.filter((report) => report.difference !== 0).length;

  return (
    <div className="space-y-5">
      <section className="panel grid grid-cols-2 gap-5 rounded-lg p-5 lg:grid-cols-4">
        <Stat
          detail={latest ? shortDate(latest.createdAt) : undefined}
          label="Latest check"
          value={reportsQuery.isLoading ? "…" : latest ? <Badge tone={statusTone(latest.status)}>{humanize(latest.status)}</Badge> : "None yet"}
        />
        <Stat detail="All time" label="Reports" value={reportsQuery.isLoading ? "…" : reports.length} />
        <Stat detail="Totals that didn't agree" label="With a difference" value={reportsQuery.isLoading ? "…" : <span className={cn(withDifference && "text-warning")}>{withDifference}</span>} />
        <Stat detail="Waiting for a person to look" label="Open discrepancies" value={discrepanciesQuery.isLoading ? "…" : <span className={cn(discrepancies.length && "text-sell")}>{discrepancies.length}</span>} />
      </section>

      <Card>
        <CardHeader>
          <CardTitle>Discrepancies</CardTitle>
          <CardDescription>Balances that didn&apos;t match between the ledger, wallets, the chain and the matching engine.</CardDescription>
        </CardHeader>
        <DiscrepancyTable error={discrepanciesQuery.error} loading={discrepanciesQuery.isLoading} onRetry={() => void discrepanciesQuery.refetch()} rows={discrepancies} />
      </Card>

      <Card>
        <CardHeader
          actions={
            <Button disabled={exportCsv.isPending} onClick={() => exportCsv.mutate()} size="sm" variant="secondary">
              <Download aria-hidden />
              {exportCsv.isPending ? "Exporting…" : "Export CSV"}
            </Button>
          }
        >
          <CardTitle>Reports</CardTitle>
          <CardDescription>One row per check. Run daily by the backend.</CardDescription>
        </CardHeader>
        <div className="flex flex-col gap-2 border-b border-border/60 p-3 sm:flex-row">
          <Search aria-label="Search reports" className="sm:w-64" onChange={(event) => setSearch(event.target.value)} placeholder="Search type or scope" value={search} />
          <Select
            className="sm:w-48"
            label="Status"
            onValueChange={setStatus}
            options={[{ value: "ALL", label: "Any status" }, ...statuses.map((value) => ({ value, label: humanize(value) }))]}
            value={status}
          />
        </div>
        {reportsQuery.isLoading ? (
          <LoadingState className="border-0 bg-transparent shadow-none" label="Loading reports" rows={3} />
        ) : reportsQuery.isError ? (
          <div className="p-4">
            <ErrorState error={reportsQuery.error} onRetry={() => void reportsQuery.refetch()} title="Reports didn't load" />
          </div>
        ) : !filtered.length ? (
          <EmptyState detail={reports.length ? "No report matches these filters." : "The first report appears after the daily check runs."} framed={false} title="No reports" />
        ) : (
          <ReportTable reports={filtered} />
        )}
      </Card>
    </div>
  );
}

function ReportTable({ reports }: Readonly<{ reports: ReconciliationReport[] }>) {
  return (
    <DataTable
      caption="Reconciliation reports"
      columns={["Run", "Check", "Scope", "Result", { label: "Difference", align: "right" }]}
      framed={false}
      minWidth={640}
      rowKey={(index) => reports[index].id}
      rows={reports.map((report) => [
        <span className="text-mist" key="created">
          {shortDate(report.createdAt)}
        </span>,
        humanize(report.type),
        <span className="font-mono text-xs" key="scope">
          {report.scope}
        </span>,
        <Badge key="status" tone={statusTone(report.status)}>
          {humanize(report.status)}
        </Badge>,
        <span className={cn(report.difference !== 0 ? "font-medium text-warning" : "text-mist")} key="difference">
          {formatAmount(report.difference)}
        </span>
      ])}
    />
  );
}

function DiscrepancyTable({ rows, loading, error, onRetry }: Readonly<{ rows: ReconciliationDiscrepancy[]; loading: boolean; error: unknown; onRetry: () => void }>) {
  if (loading) return <LoadingState className="border-0 bg-transparent shadow-none" label="Loading discrepancies" rows={2} />;
  if (error) {
    return (
      <div className="p-4">
        <ErrorState error={error} onRetry={onRetry} title="Discrepancies didn't load" />
      </div>
    );
  }
  if (!rows.length) return <EmptyState detail="Every balance agreed on the last run." framed={false} title="No open discrepancies" />;
  return (
    <DataTable
      caption="Discrepancies"
      columns={["Detected", "Severity", "Scope", "What didn't match", { label: "Difference", align: "right" }]}
      framed={false}
      minWidth={760}
      rowKey={(index) => rows[index].id}
      rows={rows.map((row) => [
        <span className="text-mist" key="detected">
          {shortDate(row.detectedAt)}
        </span>,
        <Badge key="severity" tone={statusTone(row.severity)}>
          {humanize(row.severity)}
        </Badge>,
        <span className="font-mono text-xs" key="scope">
          {row.scope}
        </span>,
        <span className="block max-w-md whitespace-normal" key="details">
          {row.details}
        </span>,
        <span className="font-medium text-warning" key="difference">
          {formatAmount(row.difference)}
        </span>
      ])}
    />
  );
}
