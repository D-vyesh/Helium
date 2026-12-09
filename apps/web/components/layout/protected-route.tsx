"use client";

import { HeliumMark } from "@/components/brand/helium-mark";
import { ButtonLink } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useAuthStore } from "@/features/auth/store";
import { getAuthTokens } from "@/features/auth/token-store";
import { heliumApi } from "@/lib/api/client";
import { isApiError } from "@/lib/api/errors";
import { queryKeys } from "@/lib/query/keys";
import { useQuery } from "@tanstack/react-query";
import { LockKeyhole, ShieldOff } from "lucide-react";
import { usePathname } from "next/navigation";
import { useEffect, useState, type ReactNode } from "react";

export function ProtectedRoute({
  children,
  roles
}: Readonly<{
  children: ReactNode;
  roles?: readonly string[];
}>) {
  const pathname = usePathname();
  const user = useAuthStore((state) => state.user);
  const setUser = useAuthStore((state) => state.setUser);
  const endSession = useAuthStore((state) => state.endSession);
  const hasRole = useAuthStore((state) => state.hasRole);
  const [hydrated, setHydrated] = useState(false);

  useEffect(() => setHydrated(true), []);

  const hasTokens = hydrated && Boolean(getAuthTokens());

  // Validate/restore the session against the backend whenever tokens exist.
  const sessionQuery = useQuery({
    queryKey: queryKeys.session,
    queryFn: heliumApi.session,
    enabled: hasTokens,
    staleTime: 60_000,
    retry: (failureCount, error) => !(isApiError(error) && (error.isUnauthorized || error.isForbidden)) && failureCount < 2
  });

  useEffect(() => {
    if (sessionQuery.data) {
      setUser(sessionQuery.data);
    }
  }, [sessionQuery.data, setUser]);

  useEffect(() => {
    if (sessionQuery.error && isApiError(sessionQuery.error) && sessionQuery.error.isUnauthorized) {
      endSession();
    }
  }, [sessionQuery.error, endSession]);

  if (!hydrated || (hasTokens && !user && sessionQuery.isLoading)) {
    return <SessionSplash />;
  }

  if (!hasTokens || (!user && sessionQuery.isError)) {
    const next = pathname && pathname !== "/" ? `?next=${encodeURIComponent(pathname)}` : "";
    return (
      <GateCard
        action={<ButtonLink href={`/login${next}`}>Log in</ButtonLink>}
        detail="Log in to see your balances, orders and account settings."
        icon={<LockKeyhole aria-hidden className="h-5 w-5" />}
        secondary={
          <ButtonLink href="/signup" variant="ghost">
            Create an account
          </ButtonLink>
        }
        title="Log in to continue"
      />
    );
  }

  if (roles && !hasRole([...roles])) {
    return (
      <GateCard
        action={<ButtonLink href="/dashboard">Back to overview</ButtonLink>}
        detail="This area is for exchange operators. Ask an administrator if you need access."
        icon={<ShieldOff aria-hidden className="h-5 w-5" />}
        title="You don't have access to this page"
      />
    );
  }

  return <>{children}</>;
}

function SessionSplash() {
  return (
    <div aria-busy="true" className="grid min-h-dvh place-items-center p-6" role="status">
      <div className="flex flex-col items-center gap-4">
        <HeliumMark className="h-10 w-10" />
        <Skeleton className="h-1 w-32 rounded-full" />
        <span className="sr-only">Restoring your session</span>
      </div>
    </div>
  );
}

function GateCard({
  icon,
  title,
  detail,
  action,
  secondary
}: Readonly<{ icon: ReactNode; title: string; detail: string; action: ReactNode; secondary?: ReactNode }>) {
  return (
    <main className="grid min-h-dvh place-items-center px-5 py-10">
      <div className="panel-raised w-full max-w-md rounded-xl p-7 text-center">
        <span className="mx-auto grid h-11 w-11 place-items-center rounded-full border border-border bg-white/[0.04] text-pearl">{icon}</span>
        <h1 className="mt-4 text-title-lg text-pearl">{title}</h1>
        <p className="mt-2 text-sm text-mist">{detail}</p>
        <div className="mt-6 flex flex-col justify-center gap-2 sm:flex-row">
          {action}
          {secondary}
        </div>
      </div>
    </main>
  );
}
