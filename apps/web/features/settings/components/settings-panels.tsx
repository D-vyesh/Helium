"use client";

import { Badge, statusTone } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Dialog } from "@/components/ui/dialog";
import { Field, Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { SegmentedControl } from "@/components/ui/segmented";
import { Select } from "@/components/ui/select";
import { ErrorState, LoadingState } from "@/components/ui/state";
import { Switch } from "@/components/ui/switch";
import { Tabs } from "@/components/ui/tabs";
import { toast } from "@/components/ui/toast";
import { BackupCodesList, ChangePasswordForm, TotpDisableForm, TotpSetupForm } from "@/features/auth/components/auth-forms";
import { useAuthStore } from "@/features/auth/store";
import { pairLabel, useMarkets } from "@/features/market-data/hooks";
import { heliumApi } from "@/lib/api/client";
import { errorMessage } from "@/lib/api/errors";
import type { AuthSession, SessionUser, UserPreferences, UserPreferencesBody } from "@/lib/api/types";
import { TIMEFRAMES } from "@/lib/market/candles";
import { queryKeys } from "@/lib/query/keys";
import { humanize, shortDate } from "@/lib/utils/format";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Laptop, Smartphone } from "lucide-react";
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { ApiKeysSection } from "./api-keys";
import { PriceAlertsSection } from "./price-alerts";

const TABS = ["profile", "security", "preferences", "alerts", "api-keys"] as const;
type SettingsTab = (typeof TABS)[number];

export function SettingsPanel() {
  const params = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();
  const requested = params.get("tab");
  const tab: SettingsTab = (TABS as readonly string[]).includes(requested ?? "") ? (requested as SettingsTab) : "profile";
  const session = useQuery({ queryKey: queryKeys.session, queryFn: heliumApi.session });

  if (session.isLoading) return <LoadingState label="Loading your account" rows={4} />;
  if (session.isError || !session.data) {
    return <ErrorState error={session.error} onRetry={() => void session.refetch()} title="Your account didn't load" />;
  }
  const profile = session.data;

  return (
    <Tabs
      label="Settings sections"
      onValueChange={(value) => router.replace(value === "profile" ? pathname : `${pathname}?tab=${value}`, { scroll: false })}
      tabs={[
        { value: "profile", label: "Profile", content: <ProfileSection profile={profile} /> },
        {
          value: "security",
          label: "Security",
          content: <SecuritySection profile={profile} />,
          badge: profile.mfaEnabled ? null : <span aria-label="needs attention" className="h-1.5 w-1.5 rounded-full bg-warning" />
        },
        { value: "preferences", label: "Preferences", content: <PreferencesSection /> },
        { value: "alerts", label: "Price alerts", content: <PriceAlertsSection /> },
        { value: "api-keys", label: "API keys", content: <ApiKeysSection /> }
      ]}
      value={tab}
    />
  );
}

/* ---- Shared layout ------------------------------------------------------- */

function SettingsCard({ title, description, actions, children }: Readonly<{ title: string; description?: ReactNode; actions?: ReactNode; children?: ReactNode }>) {
  return (
    <Card>
      <CardHeader actions={actions}>
        <CardTitle>{title}</CardTitle>
        {description ? <CardDescription>{description}</CardDescription> : null}
      </CardHeader>
      {children ? <CardContent>{children}</CardContent> : null}
    </Card>
  );
}

function Row({ label, children }: Readonly<{ label: string; children: ReactNode }>) {
  return (
    <div className="grid gap-1 border-b border-border/50 py-3 last:border-0 sm:grid-cols-[200px_minmax(0,1fr)] sm:gap-4">
      <dt className="text-sm text-mist">{label}</dt>
      <dd className="text-sm text-pearl">{children}</dd>
    </div>
  );
}

/* ---- Profile ------------------------------------------------------------- */

function ProfileSection({ profile }: Readonly<{ profile: SessionUser }>) {
  const extraRoles = profile.roles.filter((role) => role !== "USER");
  return (
    <div className="max-w-3xl space-y-5">
      <SettingsCard title="Account">
        <dl>
          <Row label="Name">{profile.displayName || <span className="text-mist">Not set</span>}</Row>
          <Row label="Email">
            <span className="inline-flex flex-wrap items-center gap-2">
              {profile.email}
              <Badge tone={profile.emailVerified ? "success" : "warning"}>{profile.emailVerified ? "Verified" : "Not verified"}</Badge>
            </span>
          </Row>
          <Row label="Account status">
            <Badge tone={statusTone(profile.status)}>{humanize(profile.status)}</Badge>
          </Row>
          <Row label="Two-step verification">
            {profile.mfaEnabled ? (
              <Badge tone="success">On</Badge>
            ) : (
              <span className="inline-flex flex-wrap items-center gap-2">
                <Badge tone="warning">Off</Badge>
                <Link className="text-ion underline-offset-4 hover:underline" href="/settings?tab=security" scroll={false}>
                  Turn it on
                </Link>
              </span>
            )}
          </Row>
          {extraRoles.length ? <Row label="Roles">{extraRoles.map(humanize).join(", ")}</Row> : null}
          <Row label="Member since">{new Date(profile.createdAt).toLocaleDateString(undefined, { dateStyle: "long" })}</Row>
        </dl>
      </SettingsCard>
    </div>
  );
}

/* ---- Security ------------------------------------------------------------ */

function SecuritySection({ profile }: Readonly<{ profile: SessionUser }>) {
  const queryClient = useQueryClient();
  const [changingPassword, setChangingPassword] = useState(false);
  const [mfaMode, setMfaMode] = useState<"idle" | "enable" | "disable">("idle");
  const refreshSession = () => void queryClient.invalidateQueries({ queryKey: queryKeys.session });

  return (
    <div className="max-w-3xl space-y-5">
      <SettingsCard
        actions={
          <Button onClick={() => setChangingPassword((value) => !value)} size="sm" variant={changingPassword ? "ghost" : "secondary"}>
            {changingPassword ? "Cancel" : "Change password"}
          </Button>
        }
        description="Use at least 12 characters. A long passphrase is easier to remember than a complex short one."
        title="Password"
      >
        {changingPassword ? <ChangePasswordForm onSuccess={() => setChangingPassword(false)} /> : null}
      </SettingsCard>

      <SettingsCard
        actions={
          mfaMode === "idle" ? (
            profile.mfaEnabled ? (
              <Button onClick={() => setMfaMode("disable")} size="sm" variant="ghost">
                Turn off
              </Button>
            ) : (
              <Button onClick={() => setMfaMode("enable")} size="sm">
                Turn on
              </Button>
            )
          ) : (
            <Button onClick={() => setMfaMode("idle")} size="sm" variant="ghost">
              Cancel
            </Button>
          )
        }
        description={
          profile.mfaEnabled
            ? "On. Signing in and withdrawing ask for a code from your authenticator app."
            : "Off. Withdrawals need it, and it stops someone with your password from signing in."
        }
        title="Two-step verification"
      >
        {mfaMode === "enable" ? (
          <TotpSetupForm onSuccess={refreshSession} />
        ) : mfaMode === "disable" ? (
          <div className="space-y-4">
            <Notice tone="warning">Without it, anyone with your password can sign in, and you won&apos;t be able to withdraw.</Notice>
            <TotpDisableForm
              onSuccess={() => {
                setMfaMode("idle");
                refreshSession();
              }}
            />
          </div>
        ) : null}
      </SettingsCard>

      {profile.mfaEnabled ? <BackupCodesCard /> : null}
      <SessionsCard />
    </div>
  );
}

function BackupCodesCard() {
  const [open, setOpen] = useState(false);
  const [code, setCode] = useState("");
  const [codes, setCodes] = useState<string[] | null>(null);
  const regenerate = useMutation({
    mutationFn: () => heliumApi.regenerateBackupCodes(code),
    onSuccess: (response) => {
      setCodes(response.codes);
      setCode("");
      setOpen(false);
    }
  });
  return (
    <SettingsCard
      actions={
        !open && !codes ? (
          <Button onClick={() => setOpen(true)} size="sm" variant="secondary">
            Make new codes
          </Button>
        ) : null
      }
      description="One-time codes for signing in if you lose your phone. Making new codes cancels the old ones."
      title="Backup codes"
    >
      {codes ? (
        <div className="space-y-3">
          <BackupCodesList codes={codes} />
          <Button onClick={() => setCodes(null)} size="sm" variant="ghost">
            I&apos;ve saved them
          </Button>
        </div>
      ) : open ? (
        <form
          className="max-w-md space-y-3"
          noValidate
          onSubmit={(event) => {
            event.preventDefault();
            if (/^\d{6}$/.test(code)) regenerate.mutate();
          }}
        >
          <Field hint="Enter a current code from your authenticator app." htmlFor="backup-totp" label="Authentication code">
            <Input
              autoComplete="one-time-code"
              autoFocus
              className="num max-w-48 tracking-[0.3em]"
              id="backup-totp"
              inputMode="numeric"
              maxLength={6}
              onChange={(event) => setCode(event.target.value.replace(/\D/g, ""))}
              placeholder="000000"
              value={code}
            />
          </Field>
          {regenerate.isError ? <Notice tone="danger">{errorMessage(regenerate.error)}</Notice> : null}
          <div className="flex gap-2">
            <Button disabled={regenerate.isPending || code.length !== 6} type="submit">
              {regenerate.isPending ? "Making codes…" : "Make new codes"}
            </Button>
            <Button onClick={() => setOpen(false)} variant="ghost">
              Cancel
            </Button>
          </div>
        </form>
      ) : null}
    </SettingsCard>
  );
}

function deviceIcon(session: AuthSession) {
  return /mobile|iphone|android/i.test(`${session.deviceName} ${session.userAgent}`) ? Smartphone : Laptop;
}

function SessionsCard() {
  const queryClient = useQueryClient();
  const endSession = useAuthStore((state) => state.endSession);
  const sessions = useQuery({ queryKey: queryKeys.authSessions, queryFn: heliumApi.sessions });
  const [confirmAll, setConfirmAll] = useState(false);
  const refresh = () => void queryClient.invalidateQueries({ queryKey: queryKeys.authSessions });
  const revoke = useMutation({
    mutationFn: heliumApi.revokeSession,
    onSuccess: (_, sessionId) => {
      if (sessions.data?.find((session) => session.id === sessionId)?.current) {
        endSession();
        return;
      }
      toast("Device signed out", "success");
      refresh();
    },
    onError: (error) => toast(errorMessage(error), "danger")
  });
  const revokeAll = useMutation({
    mutationFn: heliumApi.revokeAllSessions,
    onSuccess: () => {
      setConfirmAll(false);
      endSession();
    }
  });
  const active = (sessions.data ?? [])
    .filter((session) => session.status === "ACTIVE")
    .sort((left, right) => Number(right.current) - Number(left.current) || Date.parse(right.lastSeenAt) - Date.parse(left.lastSeenAt));

  return (
    <Card>
      <CardHeader
        actions={
          active.length > 1 ? (
            <Button onClick={() => setConfirmAll(true)} size="sm" variant="ghost">
              Sign out everywhere
            </Button>
          ) : null
        }
      >
        <CardTitle>Signed-in devices</CardTitle>
        <CardDescription>If you don&apos;t recognise a device, sign it out and change your password.</CardDescription>
      </CardHeader>
      {sessions.isLoading ? (
        <LoadingState className="border-0 bg-transparent shadow-none" label="Loading devices" rows={2} />
      ) : sessions.isError ? (
        <div className="p-4">
          <ErrorState error={sessions.error} onRetry={() => void sessions.refetch()} title="Your devices didn't load" />
        </div>
      ) : (
        <ul className="divide-y divide-border/50">
          {active.map((session) => {
            const Icon = deviceIcon(session);
            return (
              <li className="flex items-center gap-3 px-4 py-3.5" key={session.id}>
                <span className="grid h-9 w-9 shrink-0 place-items-center rounded-full border border-border bg-white/[0.03] text-mist">
                  <Icon aria-hidden className="h-4 w-4" />
                </span>
                <div className="min-w-0 flex-1">
                  <p className="flex flex-wrap items-center gap-2 text-sm font-medium text-pearl">
                    {session.deviceName || session.browser || "Unknown device"}
                    {session.current ? <Badge tone="info">This device</Badge> : null}
                  </p>
                  <p className="num mt-0.5 truncate text-xs text-mist">
                    {session.ipAddress} · Active {shortDate(session.lastSeenAt)}
                  </p>
                </div>
                <Button disabled={revoke.isPending} onClick={() => revoke.mutate(session.id)} size="sm" variant="ghost">
                  Sign out
                </Button>
              </li>
            );
          })}
        </ul>
      )}
      <Dialog
        description="Every device, including this one, is signed out. You'll need your password and authenticator code to sign back in."
        footer={
          <>
            <Button onClick={() => setConfirmAll(false)} variant="ghost">
              Cancel
            </Button>
            <Button disabled={revokeAll.isPending} onClick={() => revokeAll.mutate()} variant="danger">
              {revokeAll.isPending ? "Signing out…" : "Sign out everywhere"}
            </Button>
          </>
        }
        onClose={() => setConfirmAll(false)}
        open={confirmAll}
        size="sm"
        title="Sign out of every device?"
      >
        {revokeAll.isError ? <Notice tone="danger">{errorMessage(revokeAll.error)}</Notice> : null}
      </Dialog>
    </Card>
  );
}

/* ---- Preferences --------------------------------------------------------- */

function bodyFrom(preferences: UserPreferences): UserPreferencesBody {
  return {
    theme: preferences.theme,
    timezone: preferences.timezone,
    language: preferences.language,
    preferredFiat: preferences.preferredFiat,
    chartInterval: preferences.chartInterval,
    chartStyle: preferences.chartStyle,
    defaultMarket: preferences.defaultMarket,
    sidebarLayout: preferences.sidebarLayout,
    workspaceLayout: preferences.workspaceLayout ?? {},
    orderDefaults: preferences.orderDefaults ?? {},
    notificationPreferences: preferences.notificationPreferences ?? {}
  };
}

const NOTIFY_CHANNELS = [
  { key: "inApp", label: "In the app", detail: "The bell in the top bar" },
  { key: "email", label: "Email", detail: "Sent to your account email" }
];
const NOTIFY_TOPICS = [
  { key: "orders", label: "Orders", detail: "Placed, cancelled or expired" },
  { key: "trades", label: "Fills", detail: "When an order fills" },
  { key: "security", label: "Security", detail: "New sign-ins and account changes" },
  { key: "market", label: "Price alerts", detail: "When an alert you set fires" }
];

function PreferencesSection() {
  const queryClient = useQueryClient();
  const markets = useMarkets();
  const query = useQuery({ queryKey: queryKeys.preferences, queryFn: heliumApi.preferences });
  const [draft, setDraft] = useState<UserPreferencesBody | null>(null);
  const saved = useRef("");
  const save = useMutation({
    mutationFn: heliumApi.updatePreferences,
    onSuccess: (preferences) => {
      saved.current = JSON.stringify(bodyFrom(preferences));
      queryClient.setQueryData(queryKeys.preferences, preferences);
    }
  });

  useEffect(() => {
    if (!query.data || draft) return;
    const body = bodyFrom(query.data);
    saved.current = JSON.stringify(body);
    setDraft(body);
  }, [query.data, draft]);

  // Save shortly after the last change, so a burst of edits is one request.
  const { mutate } = save;
  useEffect(() => {
    if (!draft) return;
    if (JSON.stringify(draft) === saved.current) return;
    const timer = window.setTimeout(() => mutate(draft), 600);
    return () => window.clearTimeout(timer);
  }, [draft, mutate]);

  if (query.isLoading || (!draft && !query.isError)) return <LoadingState label="Loading preferences" rows={4} />;
  if (query.isError || !draft) return <ErrorState error={query.error} onRetry={() => void query.refetch()} title="Your preferences didn't load" />;

  const set = <K extends keyof UserPreferencesBody>(key: K, value: UserPreferencesBody[K]) => setDraft((current) => (current ? { ...current, [key]: value } : current));
  const setOrderDefault = (key: string, value: string) => setDraft((current) => (current ? { ...current, orderDefaults: { ...current.orderDefaults, [key]: value } } : current));
  const setNotify = (key: string, value: boolean) =>
    setDraft((current) => (current ? { ...current, notificationPreferences: { ...current.notificationPreferences, [key]: value } } : current));
  const dirty = JSON.stringify(draft) !== saved.current;
  const status = save.isPending || dirty ? "Saving…" : save.isError ? "Not saved" : "Saved";

  return (
    <div className="max-w-3xl space-y-5">
      <p aria-live="polite" className="flex items-center gap-2 text-xs text-mist">
        <span aria-hidden className={`h-1.5 w-1.5 rounded-full ${save.isError ? "bg-sell" : save.isPending || dirty ? "bg-warning" : "bg-buy"}`} />
        {status === "Saved" ? "Changes save automatically." : status}
      </p>
      {save.isError ? (
        <Notice title="Your last change wasn't saved" tone="danger">
          {errorMessage(save.error)}{" "}
          <button className="font-medium text-ion hover:underline" onClick={() => mutate(draft)} type="button">
            Try again
          </button>
        </Notice>
      ) : null}

      <SettingsCard description="Where the trade screen opens and how it looks." title="Trading">
        <div className="grid gap-4 sm:grid-cols-2">
          <Field htmlFor="pref-market" label="Market to open">
            <Select
              id="pref-market"
              label="Market to open"
              onValueChange={(value) => set("defaultMarket", value)}
              options={(markets.data ?? [{ symbol: draft.defaultMarket, baseAsset: "", quoteAsset: "" }]).map((market) => ({
                value: market.symbol,
                label: pairLabel(market.symbol, market.baseAsset ? market : null)
              }))}
              value={draft.defaultMarket}
            />
          </Field>
          <Field htmlFor="pref-interval" label="Chart timeframe">
            <Select
              id="pref-interval"
              label="Chart timeframe"
              onValueChange={(value) => set("chartInterval", value)}
              options={TIMEFRAMES.map((item) => ({ value: item.label, label: item.label }))}
              value={TIMEFRAMES.find((item) => item.label === draft.chartInterval || item.api === draft.chartInterval)?.label ?? "15m"}
            />
          </Field>
          <Field label="Chart style">
            <SegmentedControl
              className="w-full"
              label="Chart style"
              onChange={(value) => set("chartStyle", value)}
              options={[
                { value: "CANDLES", label: "Candles" },
                { value: "BARS", label: "Bars" },
                { value: "LINE", label: "Line" }
              ]}
              value={String(draft.chartStyle || "CANDLES")}
            />
          </Field>
          <Field label="Order type">
            <SegmentedControl
              className="w-full"
              label="Default order type"
              onChange={(value) => setOrderDefault("type", value)}
              options={[
                { value: "LIMIT", label: "Limit" },
                { value: "MARKET", label: "Market" },
                { value: "STOP_LIMIT", label: "Stop" }
              ]}
              value={String(draft.orderDefaults.type ?? "LIMIT")}
            />
          </Field>
          <Field label="Order side">
            <SegmentedControl
              className="w-full"
              label="Default order side"
              onChange={(value) => setOrderDefault("side", value)}
              options={[
                { value: "BUY", label: "Buy", tone: "buy" },
                { value: "SELL", label: "Sell", tone: "sell" }
              ]}
              value={String(draft.orderDefaults.side ?? "BUY")}
            />
          </Field>
        </div>
      </SettingsCard>

      <SettingsCard description="Used for dates, times and estimated values." title="Region">
        <div className="grid gap-4 sm:grid-cols-2">
          <Field hint="For example Europe/London or Asia/Kolkata" htmlFor="pref-timezone" label="Time zone">
            <Input id="pref-timezone" onChange={(event) => set("timezone", event.target.value)} value={draft.timezone} />
          </Field>
          <Field htmlFor="pref-fiat" label="Show values in">
            <Select
              id="pref-fiat"
              label="Show values in"
              onValueChange={(value) => set("preferredFiat", value)}
              options={["USD", "EUR", "GBP", "INR", "JPY"].map((code) => ({ value: code, label: code }))}
              value={draft.preferredFiat || "USD"}
            />
          </Field>
        </div>
      </SettingsCard>

      <SettingsCard description="Choose where notifications reach you and what they cover." title="Notifications">
        <div className="grid gap-6 sm:grid-cols-2">
          <fieldset className="space-y-4">
            <legend className="mb-3 text-xs font-medium text-mist">Where</legend>
            {NOTIFY_CHANNELS.map((item) => (
              <Switch
                checked={Boolean(draft.notificationPreferences[item.key] ?? true)}
                description={item.detail}
                key={item.key}
                label={item.label}
                onCheckedChange={(value) => setNotify(item.key, value)}
              />
            ))}
          </fieldset>
          <fieldset className="space-y-4">
            <legend className="mb-3 text-xs font-medium text-mist">About</legend>
            {NOTIFY_TOPICS.map((item) => (
              <Switch
                checked={Boolean(draft.notificationPreferences[item.key] ?? true)}
                description={item.detail}
                key={item.key}
                label={item.label}
                onCheckedChange={(value) => setNotify(item.key, value)}
              />
            ))}
          </fieldset>
        </div>
      </SettingsCard>
    </div>
  );
}
