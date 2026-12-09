"use client";

import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Dialog } from "@/components/ui/dialog";
import { Field, Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { EmptyState, ErrorState, LoadingState } from "@/components/ui/state";
import { DataTable } from "@/components/ui/table";
import { toast } from "@/components/ui/toast";
import { heliumApi } from "@/lib/api/client";
import { errorMessage } from "@/lib/api/errors";
import type { ApiKeyView, CreatedApiKey } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { cn } from "@/lib/utils/cn";
import { shortDate } from "@/lib/utils/format";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Check, Copy, KeyRound, Plus } from "lucide-react";
import { useState } from "react";

const SCOPES = [
  { value: "read", label: "Read", detail: "Balances, orders and history" },
  { value: "trade", label: "Trade", detail: "Place and cancel orders" },
  { value: "withdraw", label: "Withdraw", detail: "Request withdrawals (still confirmed by email and code)" }
] as const;

const IP_PATTERN = /^(\d{1,3}(\.\d{1,3}){3}(\/\d{1,2})?|[0-9a-fA-F:]+(\/\d{1,3})?)$/;

function keyState(key: ApiKeyView): { label: string; tone: "success" | "neutral" | "warning" } {
  if (key.revokedAt) return { label: "Revoked", tone: "neutral" };
  if (key.expiresAt && Date.parse(key.expiresAt) < Date.now()) return { label: "Expired", tone: "neutral" };
  if (key.expiresAt && Date.parse(key.expiresAt) - Date.now() < 7 * 24 * 60 * 60 * 1000) return { label: "Expires soon", tone: "warning" };
  return { label: "Active", tone: "success" };
}

export function ApiKeysSection() {
  const queryClient = useQueryClient();
  const query = useQuery({ queryKey: queryKeys.apiKeys, queryFn: heliumApi.apiKeys });
  const [creating, setCreating] = useState(false);
  const [secret, setSecret] = useState<CreatedApiKey | null>(null);
  const [revoking, setRevoking] = useState<ApiKeyView | null>(null);
  const [rotating, setRotating] = useState<ApiKeyView | null>(null);
  const [showRevoked, setShowRevoked] = useState(false);
  const refresh = () => void queryClient.invalidateQueries({ queryKey: queryKeys.apiKeys });

  const revoke = useMutation({
    mutationFn: (keyId: string) => heliumApi.revokeApiKey(keyId),
    onSuccess: () => {
      toast("Key revoked", "success");
      setRevoking(null);
      refresh();
    }
  });
  const rotate = useMutation({
    mutationFn: (keyId: string) => heliumApi.rotateApiKey(keyId),
    onSuccess: (created) => {
      setRotating(null);
      setSecret(created);
      refresh();
    }
  });

  const keys = query.data ?? [];
  const active = keys.filter((key) => !key.revokedAt);
  const shown = showRevoked ? keys : active;

  return (
    <Card>
      <CardHeader
        actions={
          <Button onClick={() => setCreating(true)} size="sm">
            <Plus aria-hidden />
            Create key
          </Button>
        }
      >
        <CardTitle>API keys</CardTitle>
        <CardDescription>Let your own software read your account or trade on it. Each key&apos;s secret is shown once.</CardDescription>
      </CardHeader>
      {query.isLoading ? (
        <LoadingState className="border-0 bg-transparent shadow-none" label="Loading API keys" rows={2} />
      ) : query.isError ? (
        <div className="p-4">
          <ErrorState error={query.error} onRetry={() => void query.refetch()} title="Your API keys didn't load" />
        </div>
      ) : !shown.length ? (
        <EmptyState
          action={
            <Button onClick={() => setCreating(true)} variant="secondary">
              Create your first key
            </Button>
          }
          detail="Keys are useful for trading bots and portfolio trackers. Give each one only the access it needs."
          framed={false}
          icon={<KeyRound aria-hidden className="h-4 w-4" />}
          title="No API keys"
        />
      ) : (
        <DataTable
          caption="API keys"
          columns={["Name", "Key ID", "Access", "IP allowlist", "Expires", "Status", { label: <span className="sr-only">Actions</span>, align: "right" }]}
          framed={false}
          minWidth={820}
          rowKey={(index) => shown[index].keyId}
          rows={shown.map((key) => {
            const state = keyState(key);
            return [
              <span className="font-medium text-pearl" key="label">
                {key.label}
              </span>,
              <span className="font-mono text-xs" key="id">
                {key.keyId}
              </span>,
              <span className="flex flex-wrap gap-1" key="scopes">
                {key.scopes.split(",").map((scope) => (
                  <Badge key={scope} tone={scope.trim() === "withdraw" ? "warning" : "neutral"}>
                    {scope.trim()}
                  </Badge>
                ))}
              </span>,
              key.ipAllowlist ? <span className="font-mono text-xs">{key.ipAllowlist.split(",").join(", ")}</span> : <span className="text-mist">Any IP</span>,
              key.expiresAt ? shortDate(key.expiresAt) : <span className="text-mist">Never</span>,
              <Badge key="state" tone={state.tone}>
                {state.label}
              </Badge>,
              key.revokedAt ? null : (
                <span className="inline-flex gap-1" key="actions">
                  <Button onClick={() => setRotating(key)} size="sm" variant="ghost">
                    Rotate
                  </Button>
                  <Button className="text-sell hover:text-sell" onClick={() => setRevoking(key)} size="sm" variant="ghost">
                    Revoke
                  </Button>
                </span>
              )
            ];
          })}
        />
      )}
      {keys.length > active.length ? (
        <div className="border-t border-border/60 px-4 py-2.5">
          <button className="text-xs font-medium text-mist hover:text-pearl" onClick={() => setShowRevoked((value) => !value)} type="button">
            {showRevoked ? "Hide revoked keys" : `Show ${keys.length - active.length} revoked key${keys.length - active.length === 1 ? "" : "s"}`}
          </button>
        </div>
      ) : null}

      <CreateKeyDialog
        onClose={() => setCreating(false)}
        onCreated={(created) => {
          setCreating(false);
          setSecret(created);
          refresh();
        }}
        open={creating}
      />
      <SecretDialog created={secret} onClose={() => setSecret(null)} />

      <Dialog
        description="Software using this key stops working straight away. This can't be undone."
        footer={
          <>
            <Button onClick={() => setRevoking(null)} variant="ghost">
              Keep key
            </Button>
            <Button disabled={revoke.isPending} onClick={() => revoking && revoke.mutate(revoking.keyId)} variant="danger">
              {revoke.isPending ? "Revoking…" : "Revoke key"}
            </Button>
          </>
        }
        onClose={() => setRevoking(null)}
        open={Boolean(revoking)}
        size="sm"
        title={`Revoke “${revoking?.label ?? ""}”?`}
      >
        {revoke.isError ? <Notice tone="danger">{errorMessage(revoke.error)}</Notice> : null}
      </Dialog>

      <Dialog
        description="You get a new key ID and secret with the same access. The current key stops working as soon as the new one is issued."
        footer={
          <>
            <Button onClick={() => setRotating(null)} variant="ghost">
              Cancel
            </Button>
            <Button disabled={rotate.isPending} onClick={() => rotating && rotate.mutate(rotating.keyId)}>
              {rotate.isPending ? "Rotating…" : "Rotate key"}
            </Button>
          </>
        }
        onClose={() => setRotating(null)}
        open={Boolean(rotating)}
        size="sm"
        title={`Rotate “${rotating?.label ?? ""}”?`}
      >
        {rotate.isError ? <Notice tone="danger">{errorMessage(rotate.error)}</Notice> : null}
      </Dialog>
    </Card>
  );
}

function CreateKeyDialog({ open, onClose, onCreated }: Readonly<{ open: boolean; onClose: () => void; onCreated: (created: CreatedApiKey) => void }>) {
  const [label, setLabel] = useState("");
  const [scopes, setScopes] = useState<string[]>(["read"]);
  const [ips, setIps] = useState("");
  const [touched, setTouched] = useState(false);
  const ipList = ips
    .split(/[\s,]+/)
    .map((value) => value.trim())
    .filter(Boolean);
  const badIp = ipList.find((value) => !IP_PATTERN.test(value));
  const labelError = !label.trim() ? "Give the key a name you'll recognise." : label.trim().length > 80 ? "Keep the name under 80 characters." : undefined;
  const scopeError = scopes.length ? undefined : "Choose at least one kind of access.";
  const create = useMutation({
    mutationFn: () => heliumApi.createApiKey({ label: label.trim(), scopes, ipAllowlist: ipList.length ? ipList : undefined }),
    onSuccess: (created) => {
      setLabel("");
      setScopes(["read"]);
      setIps("");
      setTouched(false);
      onCreated(created);
    }
  });
  const toggle = (scope: string) => setScopes((current) => (current.includes(scope) ? current.filter((value) => value !== scope) : [...current, scope]));

  return (
    <Dialog description="Give the key only the access its software needs." onClose={onClose} open={open} title="Create API key">
      <form
        className="space-y-5"
        noValidate
        onSubmit={(event) => {
          event.preventDefault();
          setTouched(true);
          if (!labelError && !scopeError && !badIp) create.mutate();
        }}
      >
        <Field error={touched ? labelError : undefined} htmlFor="api-key-label" label="Name">
          <Input aria-invalid={touched && Boolean(labelError)} autoFocus id="api-key-label" onChange={(event) => setLabel(event.target.value)} placeholder="Trading bot" value={label} />
        </Field>
        <fieldset className="space-y-2">
          <legend className="mb-1.5 text-xs font-medium text-mist">Access</legend>
          {SCOPES.map((scope) => {
            const checked = scopes.includes(scope.value);
            return (
              <label
                className={cn(
                  "flex cursor-pointer items-start gap-3 rounded-md border px-3 py-2.5 transition",
                  checked ? "border-ion/40 bg-ion/[0.06]" : "border-border hover:border-mist/30"
                )}
                key={scope.value}
              >
                <input checked={checked} className="mt-0.5 h-4 w-4 accent-[#7CC4FF]" onChange={() => toggle(scope.value)} type="checkbox" />
                <span>
                  <span className="block text-sm font-medium text-pearl">{scope.label}</span>
                  <span className="block text-xs text-mist">{scope.detail}</span>
                </span>
              </label>
            );
          })}
          {touched && scopeError ? (
            <p className="text-xs text-sell" role="alert">
              {scopeError}
            </p>
          ) : null}
        </fieldset>
        <Field
          error={touched && badIp ? `“${badIp}” isn't an IP address or range.` : undefined}
          hint="Optional. Separate addresses with commas. Leave empty to allow any IP."
          htmlFor="api-key-ips"
          label="Only allow these IP addresses"
        >
          <Input className="font-mono text-[0.8125rem]" id="api-key-ips" onChange={(event) => setIps(event.target.value)} placeholder="203.0.113.7, 198.51.100.0/24" value={ips} />
        </Field>
        {scopes.includes("withdraw") ? <Notice tone="warning">Keys with withdraw access can move funds out. Restrict them to your server&apos;s IP address.</Notice> : null}
        {create.isError ? <Notice tone="danger">{errorMessage(create.error)}</Notice> : null}
        <div className="flex justify-end gap-2">
          <Button onClick={onClose} variant="ghost">
            Cancel
          </Button>
          <Button disabled={create.isPending} type="submit">
            {create.isPending ? "Creating…" : "Create key"}
          </Button>
        </div>
      </form>
    </Dialog>
  );
}

function SecretDialog({ created, onClose }: Readonly<{ created: CreatedApiKey | null; onClose: () => void }>) {
  const [copied, setCopied] = useState(false);
  const [saved, setSaved] = useState(false);
  const close = () => {
    setCopied(false);
    setSaved(false);
    onClose();
  };
  const copy = async () => {
    if (!created) return;
    try {
      await navigator.clipboard.writeText(created.secret);
      setCopied(true);
    } catch {
      toast("Copying isn't allowed here. Select the secret and copy it instead.", "danger");
    }
  };
  return (
    <Dialog
      description="Copy the secret now. For your security we only store a hash of it, so it can't be shown again."
      footer={
        <Button disabled={!saved} onClick={close}>
          Done
        </Button>
      }
      onClose={() => (saved ? close() : undefined)}
      open={Boolean(created)}
      title="Save your API secret"
    >
      {created ? (
        <div className="space-y-4">
          <div>
            <p className="text-xs font-medium text-mist">Secret</p>
            <div className="well mt-1.5 flex items-start gap-2 rounded-md py-2 pl-3 pr-2">
              <code className="min-w-0 flex-1 break-all py-0.5 font-mono text-[0.8125rem] text-pearl">{created.secret}</code>
              <Button aria-label="Copy secret" onClick={() => void copy()} size="icon" variant="ghost">
                {copied ? <Check aria-hidden className="text-buy" /> : <Copy aria-hidden />}
              </Button>
            </div>
          </div>
          <p className="text-xs text-mist">
            Access: {created.scopes.join(", ")}
            {created.expiresAt ? ` · Expires ${shortDate(created.expiresAt)}` : ""}
          </p>
          <label className="flex cursor-pointer items-center gap-2.5 text-sm text-pearl">
            <input checked={saved} className="h-4 w-4 accent-[#7CC4FF]" onChange={(event) => setSaved(event.target.checked)} type="checkbox" />
            I&apos;ve stored this secret somewhere safe
          </label>
        </div>
      ) : null}
    </Dialog>
  );
}
