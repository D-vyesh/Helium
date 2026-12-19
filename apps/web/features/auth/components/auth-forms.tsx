"use client";

import { HeliumMark } from "@/components/brand/helium-mark";
import { Button, ButtonLink } from "@/components/ui/button";
import { Field, Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { PasswordInput } from "@/components/ui/password-input";
import { Skeleton } from "@/components/ui/skeleton";
import { toast } from "@/components/ui/toast";
import { heliumApi } from "@/lib/api/client";
import { errorMessage } from "@/lib/api/errors";
import type { LoginResponse, MfaChallengeResponse } from "@/lib/api/types";
import { safeNextPath } from "@/lib/auth/redirect";
import { queryKeys } from "@/lib/query/keys";
import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Check, Copy, MailCheck } from "lucide-react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { useForm } from "react-hook-form";
import type { z } from "zod";
import {
  backupCodeSchema,
  changePasswordSchema,
  emailVerificationSchema,
  loginSchema,
  passwordResetSchema,
  resendVerificationSchema,
  resetPasswordSchema,
  signupSchema,
  totpChallengeSchema,
  totpCodeSchema
} from "../schemas";
import { useAuthStore } from "../store";
import { useSessionStatus } from "../use-session-status";

type LoginValues = z.infer<typeof loginSchema>;
type SignupValues = z.infer<typeof signupSchema>;
type PasswordResetValues = z.infer<typeof passwordResetSchema>;
type ResetPasswordValues = z.infer<typeof resetPasswordSchema>;
type ChangePasswordValues = z.infer<typeof changePasswordSchema>;
type EmailVerificationValues = z.infer<typeof emailVerificationSchema>;
type ResendVerificationValues = z.infer<typeof resendVerificationSchema>;
type TotpCodeValues = z.infer<typeof totpCodeSchema>;
type TotpChallengeValues = z.infer<typeof totpChallengeSchema>;
type BackupCodeValues = z.infer<typeof backupCodeSchema>;

const linkClass = "font-medium text-ion hover:text-pearl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring rounded-sm";
const PASSWORD_HINT = "At least 12 characters.";

/* ------------------------------------------------------------------------ */
/* Log in                                                                    */
/* ------------------------------------------------------------------------ */

export function LoginForm() {
  const router = useRouter();
  const queryClient = useQueryClient();
  const params = useSearchParams();
  const next = safeNextPath(params.get("next"));
  const startSession = useAuthStore((state) => state.startSession);
  const { isChecking, isConfirmed } = useSessionStatus();
  const [mfaSessionToken, setMfaSessionToken] = useState<string | null>(null);
  const form = useForm<LoginValues>({ resolver: zodResolver(loginSchema), defaultValues: { email: "", password: "" } });
  const login = useMutation({
    mutationFn: heliumApi.login,
    onSuccess: (response) => {
      if ("mfaSessionToken" in response) {
        setMfaSessionToken((response as MfaChallengeResponse).mfaSessionToken);
        return;
      }
      const loginResponse = response as LoginResponse;
      startSession(loginResponse);
      queryClient.setQueryData(queryKeys.session, { ...loginResponse.user, roles: loginResponse.roles });
      router.replace(next);
    }
  });

  useEffect(() => {
    if (isConfirmed) {
      router.replace(next);
    }
  }, [isConfirmed, next, router]);

  if (isChecking || isConfirmed) {
    return <AuthRedirectSplash />;
  }

  if (mfaSessionToken) {
    return <TotpChallengeForm mfaSessionToken={mfaSessionToken} next={next} onCancel={() => setMfaSessionToken(null)} />;
  }

  const errors = form.formState.errors;
  return (
    <AuthPanel
      footer={
        <p>
          New to Helium?{" "}
          <Link className={linkClass} href="/signup">
            Create an account
          </Link>
        </p>
      }
      title="Log in to Helium"
    >
      <form className="space-y-4" noValidate onSubmit={form.handleSubmit((values) => login.mutate(values))}>
        <Field error={errors.email?.message} label="Email">
          <Input aria-invalid={Boolean(errors.email)} autoComplete="email" autoFocus type="email" {...form.register("email")} />
        </Field>
        <Field
          error={errors.password?.message}
          label={
            <span className="flex items-center justify-between">
              Password
              <Link className="text-xs font-normal text-mist hover:text-pearl" href="/password-reset">
                Forgot password?
              </Link>
            </span>
          }
        >
          <PasswordInput aria-invalid={Boolean(errors.password)} autoComplete="current-password" {...form.register("password")} />
        </Field>
        {login.isError ? (
          <Notice tone="danger">
            <span>{errorMessage(login.error)}</span>
            {/verif/i.test(errorMessage(login.error)) ? (
              <span className="mt-1 block">
                <Link className="underline hover:text-pearl" href="/email-verification">
                  Verify your email or request a new code →
                </Link>
              </span>
            ) : null}
          </Notice>
        ) : null}
        <Button className="w-full" disabled={login.isPending} size="lg" type="submit">
          {login.isPending ? "Logging in…" : "Log in"}
        </Button>
      </form>
    </AuthPanel>
  );
}

export function TotpChallengeForm({
  mfaSessionToken,
  next = "/dashboard",
  onCancel
}: Readonly<{ mfaSessionToken: string; next?: string; onCancel?: () => void }>) {
  const router = useRouter();
  const queryClient = useQueryClient();
  const startSession = useAuthStore((state) => state.startSession);
  const [useBackup, setUseBackup] = useState(false);
  const totpForm = useForm<TotpChallengeValues>({ resolver: zodResolver(totpChallengeSchema), defaultValues: { code: "" } });
  const backupForm = useForm<BackupCodeValues>({ resolver: zodResolver(backupCodeSchema), defaultValues: { backupCode: "" } });
  const finish = (response: unknown) => {
    const loginResponse = response as LoginResponse;
    startSession(loginResponse);
    queryClient.setQueryData(queryKeys.session, { ...loginResponse.user, roles: loginResponse.roles });
    router.replace(next);
  };
  const totpChallenge = useMutation({ mutationFn: (values: TotpChallengeValues) => heliumApi.totpChallenge(mfaSessionToken, values.code), onSuccess: finish });
  const backupChallenge = useMutation({ mutationFn: (values: BackupCodeValues) => heliumApi.totpBackupCode(mfaSessionToken, values.backupCode), onSuccess: finish });

  return (
    <AuthPanel
      description={useBackup ? "Enter one of the backup codes you saved when you turned on two-step verification." : "Enter the 6-digit code from your authenticator app."}
      footer={
        onCancel ? (
          <button className={linkClass} onClick={onCancel} type="button">
            Use a different account
          </button>
        ) : null
      }
      title="Two-step verification"
    >
      {!useBackup ? (
        <form className="space-y-4" noValidate onSubmit={totpForm.handleSubmit((values) => totpChallenge.mutate(values))}>
          <Field error={totpForm.formState.errors.code?.message} label="Authentication code">
            <Input
              aria-invalid={Boolean(totpForm.formState.errors.code)}
              autoComplete="one-time-code"
              autoFocus
              className="num h-12 text-center text-lg tracking-[0.4em]"
              inputMode="numeric"
              maxLength={6}
              placeholder="000000"
              {...totpForm.register("code")}
            />
          </Field>
          {totpChallenge.isError ? <Notice tone="danger">{errorMessage(totpChallenge.error)}</Notice> : null}
          <Button className="w-full" disabled={totpChallenge.isPending} size="lg" type="submit">
            {totpChallenge.isPending ? "Verifying…" : "Verify"}
          </Button>
          <button className={`${linkClass} w-full text-center text-sm`} onClick={() => setUseBackup(true)} type="button">
            Use a backup code instead
          </button>
        </form>
      ) : (
        <form className="space-y-4" noValidate onSubmit={backupForm.handleSubmit((values) => backupChallenge.mutate(values))}>
          <Field error={backupForm.formState.errors.backupCode?.message} label="Backup code">
            <Input
              aria-invalid={Boolean(backupForm.formState.errors.backupCode)}
              autoComplete="off"
              autoFocus
              className="font-mono uppercase tracking-wider"
              placeholder="XXXX-XXXX"
              {...backupForm.register("backupCode")}
            />
          </Field>
          {backupChallenge.isError ? <Notice tone="danger">{errorMessage(backupChallenge.error)}</Notice> : null}
          <Button className="w-full" disabled={backupChallenge.isPending} size="lg" type="submit">
            {backupChallenge.isPending ? "Verifying…" : "Verify backup code"}
          </Button>
          <button className={`${linkClass} w-full text-center text-sm`} onClick={() => setUseBackup(false)} type="button">
            Use your authenticator app instead
          </button>
        </form>
      )}
    </AuthPanel>
  );
}

/* ------------------------------------------------------------------------ */
/* Sign up                                                                   */
/* ------------------------------------------------------------------------ */

export function SignupForm() {
  const router = useRouter();
  const { isChecking, isConfirmed } = useSessionStatus();
  const [submittedEmail, setSubmittedEmail] = useState<string | null>(null);
  const form = useForm<SignupValues>({ resolver: zodResolver(signupSchema), defaultValues: { email: "", password: "", confirmPassword: "" } });
  const codeForm = useForm<EmailVerificationValues>({ resolver: zodResolver(emailVerificationSchema), defaultValues: { token: "" } });
  const signup = useMutation({ mutationFn: heliumApi.signup, onSuccess: (_data, values) => setSubmittedEmail(values.email) });
  const verify = useMutation({ mutationFn: (values: EmailVerificationValues) => heliumApi.verifyEmail(values.token) });
  const resend = useMutation({
    mutationFn: (email: string) => heliumApi.resendVerification(email),
    onSuccess: () => toast("Verification email sent again", "success")
  });

  useEffect(() => {
    if (isConfirmed) {
      router.replace("/dashboard");
    }
  }, [isConfirmed, router]);

  if (isChecking || isConfirmed) {
    return <AuthRedirectSplash />;
  }

  if (submittedEmail) {
    if (verify.isSuccess) {
      return (
        <AuthPanel
          description="Your email address is confirmed and your account is active."
          icon={<Check aria-hidden className="h-5 w-5" />}
          title="Email verified"
        >
          <ButtonLink className="w-full" href="/login" size="lg">
            Log in
          </ButtonLink>
        </AuthPanel>
      );
    }

    return (
      <AuthPanel
        description={
          <>
            We sent a verification code and link to <span className="font-medium text-pearl">{submittedEmail}</span>. Paste the code below or open the link in that email.
          </>
        }
        footer={
          <p>
            Already verified?{" "}
            <Link className={linkClass} href="/login">
              Log in
            </Link>
          </p>
        }
        icon={<MailCheck aria-hidden className="h-5 w-5" />}
        title="Check your email"
      >
        <div className="space-y-5">
          <form className="space-y-4" noValidate onSubmit={codeForm.handleSubmit((values) => verify.mutate(values))}>
            <Field
              error={codeForm.formState.errors.token?.message ? "Enter the full code from the email." : undefined}
              label="Verification code"
            >
              <Input
                aria-invalid={Boolean(codeForm.formState.errors.token)}
                autoComplete="off"
                className="font-mono"
                placeholder="Paste code from email"
                {...codeForm.register("token")}
              />
            </Field>
            {verify.isError ? <Notice tone="danger">{errorMessage(verify.error)}</Notice> : null}
            <Button className="w-full" disabled={verify.isPending} size="lg" type="submit">
              {verify.isPending ? "Verifying…" : "Verify email"}
            </Button>
          </form>

          <div className="space-y-3 border-t border-border/70 pt-4">
            <p className="text-sm text-mist">The email can take a minute to arrive. Check your spam folder if you don&apos;t see it.</p>
            {resend.isError ? <Notice tone="danger">{errorMessage(resend.error)}</Notice> : null}
            <Button disabled={resend.isPending} onClick={() => resend.mutate(submittedEmail)} variant="secondary">
              {resend.isPending ? "Sending…" : "Send the link again"}
            </Button>
          </div>
        </div>
      </AuthPanel>
    );
  }

  const errors = form.formState.errors;
  return (
    <AuthPanel
      description="Trade spot crypto pairs against USDT."
      footer={
        <div className="space-y-1">
          <p>
            Already have an account?{" "}
            <Link className={linkClass} href="/login">
              Log in
            </Link>
          </p>
          <p>
            Waiting to verify?{" "}
            <Link className={linkClass} href="/email-verification">
              Enter verification code
            </Link>
          </p>
        </div>
      }
      title="Create your account"
    >
      <form className="space-y-4" noValidate onSubmit={form.handleSubmit((values) => signup.mutate(values))}>
        <Field error={errors.email?.message} label="Email">
          <Input aria-invalid={Boolean(errors.email)} autoComplete="email" autoFocus type="email" {...form.register("email")} />
        </Field>
        <Field error={errors.password?.message} hint={PASSWORD_HINT} label="Password">
          <PasswordInput aria-invalid={Boolean(errors.password)} autoComplete="new-password" {...form.register("password")} />
        </Field>
        <Field error={errors.confirmPassword?.message} label="Confirm password">
          <PasswordInput aria-invalid={Boolean(errors.confirmPassword)} autoComplete="new-password" {...form.register("confirmPassword")} />
        </Field>
        {signup.isError ? <Notice tone="danger">{errorMessage(signup.error)}</Notice> : null}
        <Button className="w-full" disabled={signup.isPending} size="lg" type="submit">
          {signup.isPending ? "Creating account…" : "Create account"}
        </Button>
      </form>
    </AuthPanel>
  );
}

/* ------------------------------------------------------------------------ */
/* Password reset                                                            */
/* ------------------------------------------------------------------------ */

export function PasswordResetForm() {
  const [submitted, setSubmitted] = useState(false);
  const form = useForm<PasswordResetValues>({ resolver: zodResolver(passwordResetSchema), defaultValues: { email: "" } });
  const reset = useMutation({ mutationFn: (values: PasswordResetValues) => heliumApi.requestPasswordReset(values.email), onSuccess: () => setSubmitted(true) });
  const backLink = (
    <Link className={linkClass} href="/login">
      Back to log in
    </Link>
  );

  if (submitted) {
    return (
      <AuthPanel
        description="If an account uses that email, we've sent it a link to reset the password. The link expires in 30 minutes."
        footer={backLink}
        icon={<MailCheck aria-hidden className="h-5 w-5" />}
        title="Check your email"
      />
    );
  }
  return (
    <AuthPanel description="Enter your account email and we'll send you a link to choose a new password." footer={backLink} title="Reset your password">
      <form className="space-y-4" noValidate onSubmit={form.handleSubmit((values) => reset.mutate(values))}>
        <Field error={form.formState.errors.email?.message} label="Email">
          <Input aria-invalid={Boolean(form.formState.errors.email)} autoComplete="email" autoFocus type="email" {...form.register("email")} />
        </Field>
        {reset.isError ? <Notice tone="danger">{errorMessage(reset.error)}</Notice> : null}
        <Button className="w-full" disabled={reset.isPending} size="lg" type="submit">
          {reset.isPending ? "Sending…" : "Send reset link"}
        </Button>
      </form>
    </AuthPanel>
  );
}

export function ResetPasswordForm() {
  const params = useSearchParams();
  const token = params.get("token") ?? "";
  const [success, setSuccess] = useState(false);
  const form = useForm<ResetPasswordValues>({ resolver: zodResolver(resetPasswordSchema), defaultValues: { token, newPassword: "", confirmPassword: "" } });
  const reset = useMutation({
    mutationFn: (values: ResetPasswordValues) => heliumApi.confirmPasswordReset(values.token, values.newPassword),
    onSuccess: () => setSuccess(true)
  });

  if (success) {
    return (
      <AuthPanel description="Your password has been changed. Log in with the new one." icon={<Check aria-hidden className="h-5 w-5" />} title="Password updated">
        <ButtonLink className="w-full" href="/login" size="lg">
          Log in
        </ButtonLink>
      </AuthPanel>
    );
  }
  if (!token) {
    return (
      <AuthPanel description="This reset link is missing its token. Request a new link and open it from the email." title="Link incomplete">
        <ButtonLink className="w-full" href="/password-reset" size="lg">
          Request a new link
        </ButtonLink>
      </AuthPanel>
    );
  }

  const errors = form.formState.errors;
  return (
    <AuthPanel title="Choose a new password">
      <form className="space-y-4" noValidate onSubmit={form.handleSubmit((values) => reset.mutate(values))}>
        <input type="hidden" {...form.register("token")} />
        <Field error={errors.newPassword?.message} hint={PASSWORD_HINT} label="New password">
          <PasswordInput aria-invalid={Boolean(errors.newPassword)} autoComplete="new-password" autoFocus {...form.register("newPassword")} />
        </Field>
        <Field error={errors.confirmPassword?.message} label="Confirm new password">
          <PasswordInput aria-invalid={Boolean(errors.confirmPassword)} autoComplete="new-password" {...form.register("confirmPassword")} />
        </Field>
        {errors.token ? <Notice tone="danger">This reset link isn&apos;t valid. Request a new one.</Notice> : null}
        {reset.isError ? <Notice tone="danger">{errorMessage(reset.error)}</Notice> : null}
        <Button className="w-full" disabled={reset.isPending} size="lg" type="submit">
          {reset.isPending ? "Saving…" : "Save new password"}
        </Button>
      </form>
    </AuthPanel>
  );
}

/* ------------------------------------------------------------------------ */
/* Email verification                                                        */
/* ------------------------------------------------------------------------ */

export function EmailVerificationForm() {
  const { isAuthenticated } = useSessionStatus();
  const params = useSearchParams();
  const linkToken = params.get("token") ?? "";
  const form = useForm<EmailVerificationValues>({ resolver: zodResolver(emailVerificationSchema), defaultValues: { token: linkToken } });
  const resendForm = useForm<ResendVerificationValues>({ resolver: zodResolver(resendVerificationSchema), defaultValues: { email: "" } });
  const verify = useMutation({ mutationFn: (values: EmailVerificationValues) => heliumApi.verifyEmail(values.token) });
  const { mutate: verifyMutate } = verify;
  const resend = useMutation({ mutationFn: (values: ResendVerificationValues) => heliumApi.resendVerification(values.email) });

  // Opening the emailed link verifies straight away; the ref keeps it to one request.
  const attempted = useRef(false);
  useEffect(() => {
    if (!linkToken || attempted.current) return;
    attempted.current = true;
    verifyMutate({ token: linkToken });
  }, [linkToken, verifyMutate]);

  if (verify.isSuccess) {
    return (
      <AuthPanel description="Your email address is confirmed and your account is active." icon={<Check aria-hidden className="h-5 w-5" />} title="Email verified">
        <ButtonLink className="w-full" href={isAuthenticated ? "/dashboard" : "/login"} size="lg">
          {isAuthenticated ? "Go to overview" : "Log in"}
        </ButtonLink>
      </AuthPanel>
    );
  }
  if (linkToken && (verify.isPending || verify.isIdle)) {
    return <AuthPanel description="Confirming your email address…" title="Verifying" />;
  }

  return (
    <AuthPanel
      description={linkToken ? undefined : "Paste the code from your verification email, or open the link in that email."}
      footer={
        <Link className={linkClass} href={isAuthenticated ? "/dashboard" : "/login"}>
          {isAuthenticated ? "Back to overview" : "Back to log in"}
        </Link>
      }
      title={linkToken ? "We couldn't verify that link" : "Verify your email"}
    >
      <div className="space-y-6">
        {verify.isError ? <Notice tone="danger">{errorMessage(verify.error)} The link may have expired. Send yourself a new one below.</Notice> : null}
        {!linkToken ? (
          <form className="space-y-4" noValidate onSubmit={form.handleSubmit((values) => verify.mutate(values))}>
            <Field error={form.formState.errors.token?.message ? "Enter the full code from the email." : undefined} label="Verification code">
              <Input aria-invalid={Boolean(form.formState.errors.token)} autoComplete="off" className="font-mono" {...form.register("token")} />
            </Field>
            <Button className="w-full" disabled={verify.isPending} size="lg" type="submit">
              {verify.isPending ? "Verifying…" : "Verify email"}
            </Button>
          </form>
        ) : null}
        <div className="space-y-3 border-t border-border/70 pt-5">
          <p className="text-sm font-medium text-pearl">Need a new link?</p>
          {resend.isSuccess ? (
            <Notice tone="success">If that account still needs verifying, a new link is on its way.</Notice>
          ) : (
            <form className="flex gap-2" noValidate onSubmit={resendForm.handleSubmit((values) => resend.mutate(values))}>
              <div className="min-w-0 flex-1">
                <Input
                  aria-invalid={Boolean(resendForm.formState.errors.email)}
                  aria-label="Email"
                  autoComplete="email"
                  placeholder="you@example.com"
                  type="email"
                  {...resendForm.register("email")}
                />
              </div>
              <Button disabled={resend.isPending} type="submit" variant="secondary">
                {resend.isPending ? "Sending…" : "Send link"}
              </Button>
            </form>
          )}
          {resendForm.formState.errors.email ? <p className="text-xs text-sell">{resendForm.formState.errors.email.message}</p> : null}
          {resend.isError ? <Notice tone="danger">{errorMessage(resend.error)}</Notice> : null}
        </div>
      </div>
    </AuthPanel>
  );
}

/* ------------------------------------------------------------------------ */
/* Account security forms (used in Settings)                                 */
/* ------------------------------------------------------------------------ */

export function ChangePasswordForm({ onSuccess }: Readonly<{ onSuccess?: () => void }>) {
  const form = useForm<ChangePasswordValues>({ resolver: zodResolver(changePasswordSchema), defaultValues: { currentPassword: "", newPassword: "", confirmPassword: "" } });
  const change = useMutation({
    mutationFn: (values: ChangePasswordValues) => heliumApi.changePassword(values.currentPassword, values.newPassword),
    onSuccess: () => {
      form.reset();
      toast("Password changed", "success");
      onSuccess?.();
    }
  });
  const errors = form.formState.errors;
  return (
    <form className="max-w-md space-y-4" noValidate onSubmit={form.handleSubmit((values) => change.mutate(values))}>
      <Field error={errors.currentPassword?.message} label="Current password">
        <PasswordInput aria-invalid={Boolean(errors.currentPassword)} autoComplete="current-password" {...form.register("currentPassword")} />
      </Field>
      <Field error={errors.newPassword?.message} hint={PASSWORD_HINT} label="New password">
        <PasswordInput aria-invalid={Boolean(errors.newPassword)} autoComplete="new-password" {...form.register("newPassword")} />
      </Field>
      <Field error={errors.confirmPassword?.message} label="Confirm new password">
        <PasswordInput aria-invalid={Boolean(errors.confirmPassword)} autoComplete="new-password" {...form.register("confirmPassword")} />
      </Field>
      {change.isError ? <Notice tone="danger">{errorMessage(change.error)}</Notice> : null}
      <Button disabled={change.isPending} type="submit">
        {change.isPending ? "Changing…" : "Change password"}
      </Button>
    </form>
  );
}

export function TotpSetupForm({ onSuccess }: Readonly<{ onSuccess?: () => void }>) {
  const [step, setStep] = useState<"idle" | "setup" | "done">("idle");
  const [setupData, setSetupData] = useState<{ secret: string; otpAuthUrl: string; qrCodeDataUrl: string } | null>(null);
  const [backupCodes, setBackupCodes] = useState<string[]>([]);
  const form = useForm<TotpCodeValues>({ resolver: zodResolver(totpCodeSchema), defaultValues: { code: "" } });
  const beginSetup = useMutation({
    mutationFn: heliumApi.totpSetup,
    onSuccess: (data) => {
      setSetupData(data);
      setStep("setup");
    }
  });
  const confirmSetup = useMutation({
    mutationFn: (values: TotpCodeValues) => heliumApi.totpConfirm(values.code),
    onSuccess: (data) => {
      setBackupCodes(data.backupCodes);
      setStep("done");
      onSuccess?.();
    }
  });

  if (step === "setup" && setupData) {
    return (
      <div className="grid gap-6 md:grid-cols-[auto_minmax(0,1fr)]">
        <div className="w-fit rounded-lg bg-white p-3">
          {/* eslint-disable-next-line @next/next/no-img-element -- data URL from the API */}
          <img alt="QR code to add Helium to your authenticator app" className="h-44 w-44" src={setupData.qrCodeDataUrl} />
        </div>
        <div className="space-y-4">
          <p className="text-sm text-mist">Scan the code with an authenticator app such as 1Password, Authy or Google Authenticator. Can&apos;t scan it? Enter this key instead:</p>
          <CopyValue label="Setup key" value={setupData.secret} />
          <form className="space-y-3" noValidate onSubmit={form.handleSubmit((values) => confirmSetup.mutate(values))}>
            <Field error={form.formState.errors.code?.message} label="6-digit code from the app">
              <Input
                aria-invalid={Boolean(form.formState.errors.code)}
                autoComplete="one-time-code"
                className="num max-w-48 tracking-[0.3em]"
                inputMode="numeric"
                maxLength={6}
                placeholder="000000"
                {...form.register("code")}
              />
            </Field>
            {confirmSetup.isError ? <Notice tone="danger">{errorMessage(confirmSetup.error)}</Notice> : null}
            <Button disabled={confirmSetup.isPending} type="submit">
              {confirmSetup.isPending ? "Turning on…" : "Turn on two-step verification"}
            </Button>
          </form>
        </div>
      </div>
    );
  }

  if (step === "done") {
    return (
      <div className="space-y-4">
        <Notice title="Two-step verification is on" tone="success">
          You&apos;ll be asked for a code from your authenticator app each time you log in.
        </Notice>
        <BackupCodesList codes={backupCodes} />
      </div>
    );
  }

  return (
    <div className="space-y-4">
      <p className="text-sm text-mist">Protect your account with a code from an authenticator app each time you log in or withdraw.</p>
      {beginSetup.isError ? <Notice tone="danger">{errorMessage(beginSetup.error)}</Notice> : null}
      <Button disabled={beginSetup.isPending} onClick={() => beginSetup.mutate()}>
        {beginSetup.isPending ? "Starting…" : "Set up two-step verification"}
      </Button>
    </div>
  );
}

export function TotpDisableForm({ onSuccess }: Readonly<{ onSuccess?: () => void }>) {
  const form = useForm<TotpCodeValues>({ resolver: zodResolver(totpCodeSchema), defaultValues: { code: "" } });
  const disable = useMutation({
    mutationFn: (values: TotpCodeValues) => heliumApi.totpDisable(values.code),
    onSuccess: () => {
      form.reset();
      toast("Two-step verification turned off", "info");
      onSuccess?.();
    }
  });
  return (
    <form className="max-w-md space-y-3" noValidate onSubmit={form.handleSubmit((values) => disable.mutate(values))}>
      <Field error={form.formState.errors.code?.message} hint="Enter a current code from your authenticator app to confirm." label="Authentication code">
        <Input
          aria-invalid={Boolean(form.formState.errors.code)}
          autoComplete="one-time-code"
          className="num max-w-48 tracking-[0.3em]"
          inputMode="numeric"
          maxLength={6}
          placeholder="000000"
          {...form.register("code")}
        />
      </Field>
      {disable.isError ? <Notice tone="danger">{errorMessage(disable.error)}</Notice> : null}
      <Button disabled={disable.isPending} type="submit" variant="danger">
        {disable.isPending ? "Turning off…" : "Turn off two-step verification"}
      </Button>
    </form>
  );
}

/** Backup codes with copy and download. Shown once, right after they are generated. */
export function BackupCodesList({ codes }: Readonly<{ codes: string[] }>) {
  const text = codes.join("\n");
  const download = () => {
    const url = URL.createObjectURL(new Blob([`Helium backup codes\n\n${text}\n`], { type: "text/plain" }));
    const anchor = document.createElement("a");
    anchor.href = url;
    anchor.download = "helium-backup-codes.txt";
    anchor.click();
    URL.revokeObjectURL(url);
  };
  return (
    <div className="space-y-3 rounded-lg border border-warning/30 bg-warning/[0.05] p-4">
      <div>
        <p className="text-sm font-medium text-pearl">Save your backup codes</p>
        <p className="mt-1 text-sm text-mist">Each code works once if you lose access to your authenticator app. They won&apos;t be shown again.</p>
      </div>
      <ul className="grid grid-cols-2 gap-2 sm:grid-cols-3">
        {codes.map((code) => (
          <li className="well rounded-sm px-2.5 py-1.5 text-center font-mono text-sm text-pearl" key={code}>
            {code}
          </li>
        ))}
      </ul>
      <div className="flex flex-wrap gap-2">
        <CopyButton label="Copy codes" value={text} />
        <Button onClick={download} size="sm" variant="secondary">
          Download as text
        </Button>
      </div>
    </div>
  );
}

/* ------------------------------------------------------------------------ */
/* Shared pieces                                                             */
/* ------------------------------------------------------------------------ */

function CopyValue({ label, value }: Readonly<{ label: string; value: string }>) {
  return (
    <div className="well flex items-center gap-2 rounded-md py-1.5 pl-3 pr-1.5">
      <code aria-label={label} className="min-w-0 flex-1 break-all font-mono text-xs text-pearl">
        {value}
      </code>
      <CopyButton label={`Copy ${label.toLowerCase()}`} value={value} iconOnly />
    </div>
  );
}

function CopyButton({ value, label, iconOnly = false }: Readonly<{ value: string; label: string; iconOnly?: boolean }>) {
  const [copied, setCopied] = useState(false);
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(true);
      setTimeout(() => setCopied(false), 1600);
    } catch {
      toast("Couldn't copy. Select the text and copy it manually.", "danger");
    }
  };
  const Icon = copied ? Check : Copy;
  return (
    <Button aria-label={iconOnly ? label : undefined} onClick={copy} size={iconOnly ? "icon" : "sm"} variant={iconOnly ? "ghost" : "secondary"}>
      <Icon aria-hidden className="h-4 w-4" />
      {iconOnly ? null : copied ? "Copied" : label}
    </Button>
  );
}

function AuthRedirectSplash() {
  return (
    <div aria-busy="true" className="flex flex-col items-center gap-4 py-12 text-center" role="status">
      <HeliumMark className="h-10 w-10" />
      <Skeleton className="h-1 w-32 rounded-full" />
      <span className="sr-only">Redirecting to your account</span>
    </div>
  );
}

function AuthPanel({
  title,
  description,
  icon,
  children,
  footer
}: Readonly<{ title: string; description?: ReactNode; icon?: ReactNode; children?: ReactNode; footer?: ReactNode }>) {
  return (
    <div className="animate-fade-in">
      {icon ? <span className="mb-5 grid h-10 w-10 place-items-center rounded-full border border-ion/25 bg-ion/10 text-ion">{icon}</span> : null}
      <h1 className="text-display-md font-semibold tracking-[-0.02em] text-pearl text-balance">{title}</h1>
      {description ? <p className="mt-3 text-sm leading-relaxed text-mist text-pretty">{description}</p> : null}
      {children ? <div className="mt-8">{children}</div> : null}
      {footer ? <div className="mt-8 text-sm text-mist">{footer}</div> : null}
    </div>
  );
}
