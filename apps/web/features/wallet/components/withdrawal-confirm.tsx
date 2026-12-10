"use client";

import { Button, ButtonLink } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Field, Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { MetricRow } from "@/components/ui/stat";
import { ErrorState, LoadingState } from "@/components/ui/state";
import { heliumApi } from "@/lib/api/client";
import { errorMessage } from "@/lib/api/errors";
import type { WithdrawalAuthorizationView } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { cn } from "@/lib/utils/cn";
import { formatAmount, truncateMiddle } from "@/lib/utils/format";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { CheckCircle2, Mail, ShieldCheck } from "lucide-react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useState } from "react";

/**
 * Landing page for the emailed confirmation link
 * (/wallet/withdraw/confirm?withdrawalId=…&token=…). The user reviews the
 * withdrawal, confirms the email step, then enters an authenticator code.
 * Nothing is confirmed on page load, so a link preview can't release funds.
 */
export function WithdrawalConfirm() {
  const params = useSearchParams();
  const withdrawalId = params.get("withdrawalId") ?? "";
  const token = params.get("token") ?? "";
  const queryClient = useQueryClient();
  const [state, setState] = useState<WithdrawalAuthorizationView | null>(null);
  const [code, setCode] = useState("");
  const withdrawals = useQuery({ queryKey: queryKeys.withdrawals, queryFn: heliumApi.withdrawals, enabled: Boolean(withdrawalId) });
  const authStatus = useQuery({
    queryKey: queryKeys.withdrawalAuthorization(withdrawalId),
    queryFn: () => heliumApi.withdrawalAuthorizationStatus(withdrawalId),
    enabled: Boolean(withdrawalId)
  });
  const session = useQuery({ queryKey: queryKeys.session, queryFn: heliumApi.session });

  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: queryKeys.withdrawals });
  };
  const confirmEmail = useMutation({
    mutationFn: () => heliumApi.confirmWithdrawalEmail(withdrawalId, token),
    onSuccess: (view) => {
      setState(view);
      refresh();
    }
  });
  const confirmMfa = useMutation({
    mutationFn: () => heliumApi.confirmWithdrawalMfa(withdrawalId, code),
    onSuccess: (view) => {
      setState(view);
      refresh();
    }
  });

  if (!withdrawalId || !token) {
    return (
      <ErrorState
        detail="Open the confirmation link from your email again, or request the withdrawal from your wallet once more."
        title="This confirmation link is incomplete"
      />
    );
  }
  if (withdrawals.isLoading || session.isLoading || authStatus.isLoading) return <LoadingState label="Loading withdrawal" rows={3} />;

  const withdrawal = withdrawals.data?.find((item) => item.id === withdrawalId);
  const currentAuth = state ?? authStatus.data ?? null;
  const emailDone = currentAuth?.emailConfirmed ?? false;
  const mfaDone = currentAuth?.mfaConfirmed ?? false;
  const mfaEnabled = session.data?.mfaEnabled ?? false;

  if (emailDone && mfaDone) {
    return (
      <Card className="mx-auto max-w-lg">
        <div className="flex flex-col items-center px-6 py-10 text-center">
          <CheckCircle2 aria-hidden className="h-10 w-10 text-buy" />
          <h2 className="mt-4 text-title-lg text-pearl">Withdrawal confirmed</h2>
          <p className="mt-2 max-w-sm text-sm text-mist">It now goes through review and signing, then onto the network. You can follow it in your wallet.</p>
          <ButtonLink className="mt-6" href="/wallet/withdraw">
            See its progress
          </ButtonLink>
        </div>
      </Card>
    );
  }

  return (
    <Card className="mx-auto max-w-lg">
      <div className="space-y-5 p-5 sm:p-6">
        {withdrawal ? (
          <div className="well rounded-md px-4 py-3">
            <MetricRow emphasis label="Amount" value={`${formatAmount(withdrawal.amount)} ${withdrawal.asset}`} />
            <MetricRow label="Network" value={withdrawal.network} />
            <MetricRow label="To" value={<span className="font-mono text-xs">{truncateMiddle(withdrawal.destination, 10, 8)}</span>} />
          </div>
        ) : (
          <Notice tone="warning">We couldn&apos;t find this withdrawal on your account. Make sure you are signed in as the person who requested it.</Notice>
        )}

        <ol className="space-y-4">
          <Step done={emailDone} icon={Mail} title="Confirm it was you">
            {!emailDone ? (
              <>
                <p className="text-sm text-mist">Check the amount and address above. If anything is wrong, don&apos;t confirm. Your funds stay in your wallet.</p>
                {confirmEmail.isError ? <Notice tone="danger">{errorMessage(confirmEmail.error)}</Notice> : null}
                <Button disabled={confirmEmail.isPending || !withdrawal} onClick={() => confirmEmail.mutate()}>
                  {confirmEmail.isPending ? "Confirming…" : "Yes, this was me"}
                </Button>
              </>
            ) : null}
          </Step>
          <Step active={emailDone} done={mfaDone} icon={ShieldCheck} title="Enter your authenticator code">
            {emailDone && !mfaDone ? (
              mfaEnabled ? (
                <form
                  className="space-y-3"
                  noValidate
                  onSubmit={(event) => {
                    event.preventDefault();
                    if (/^\d{6}$/.test(code)) confirmMfa.mutate();
                  }}
                >
                  <Field htmlFor="withdraw-totp" label="6-digit code">
                    <Input
                      autoComplete="one-time-code"
                      autoFocus
                      className="num max-w-40 text-center text-lg tracking-[0.3em]"
                      id="withdraw-totp"
                      inputMode="numeric"
                      maxLength={6}
                      onChange={(event) => setCode(event.target.value.replace(/\D/g, ""))}
                      value={code}
                    />
                  </Field>
                  {confirmMfa.isError ? <Notice tone="danger">{errorMessage(confirmMfa.error)}</Notice> : null}
                  <Button disabled={confirmMfa.isPending || code.length !== 6} type="submit">
                    {confirmMfa.isPending ? "Checking…" : "Release withdrawal"}
                  </Button>
                </form>
              ) : (
                <Notice title="Turn on two-step verification first" tone="warning">
                  Withdrawals need an authenticator code. Set it up in{" "}
                  <Link className="text-ion underline-offset-4 hover:underline" href="/settings?tab=security">
                    Security settings
                  </Link>
                  , then open this link again.
                </Notice>
              )
            ) : null}
          </Step>
        </ol>
      </div>
    </Card>
  );
}

function Step({
  done,
  active = true,
  icon: Icon,
  title,
  children
}: Readonly<{ done: boolean; active?: boolean; icon: typeof Mail; title: string; children?: React.ReactNode }>) {
  return (
    <li className="flex gap-3">
      <span
        className={cn(
          "grid h-8 w-8 shrink-0 place-items-center rounded-full border",
          done ? "border-buy/40 bg-buy/10 text-buy" : active ? "border-ion/40 bg-ion/10 text-ion" : "border-border text-mist"
        )}
      >
        {done ? <CheckCircle2 aria-hidden className="h-4 w-4" /> : <Icon aria-hidden className="h-4 w-4" />}
      </span>
      <div className={cn("min-w-0 flex-1 space-y-3 pt-1", !active && "opacity-60")}>
        <p className="text-sm font-medium text-pearl">
          {title}
          {done ? <span className="sr-only"> (done)</span> : null}
        </p>
        {children}
      </div>
    </li>
  );
}
