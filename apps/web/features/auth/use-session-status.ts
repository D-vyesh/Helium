"use client";

import { heliumApi } from "@/lib/api/client";
import { isApiError } from "@/lib/api/errors";
import type { SessionUser } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { useQuery } from "@tanstack/react-query";
import { useEffect, useSyncExternalStore } from "react";
import { useAuthStore } from "./store";
import { getAuthTokens, subscribeAuthTokens } from "./token-store";

function getClientHasTokens(): boolean {
  return Boolean(getAuthTokens());
}

function getServerHasTokens(): boolean {
  return false;
}

export function deriveSessionStatus(input: {
  hasTokens: boolean;
  cachedUser: SessionUser | null;
  fetchedUser: SessionUser | undefined;
  isLoading: boolean;
  isError: boolean;
}) {
  const { hasTokens, cachedUser, fetchedUser, isLoading, isError } = input;
  const user = hasTokens ? (fetchedUser ?? cachedUser) : null;
  const isChecking = hasTokens && isLoading;
  const isConfirmed = hasTokens && Boolean(fetchedUser);
  const isAuthenticated = hasTokens && (Boolean(fetchedUser) || (Boolean(cachedUser) && !isError) || isLoading);
  return { hasTokens, user, isAuthenticated, isConfirmed, isChecking };
}

/**
 * Hydration-safe check for stored auth tokens. Returns `false` during SSR and
 * the initial hydration pass so server and client HTML always match.
 */
export function useHasAuthTokens(): boolean {
  return useSyncExternalStore(subscribeAuthTokens, getClientHasTokens, getServerHasTokens);
}

/**
 * Synchronizes stored auth tokens and the cached profile against `/auth/me`
 * for public and auth routes without forcing anonymous visitors to hit the API.
 */
export function useSessionStatus() {
  const hasTokens = useHasAuthTokens();
  const user = useAuthStore((state) => state.user);
  const setUser = useAuthStore((state) => state.setUser);
  const endSession = useAuthStore((state) => state.endSession);

  const sessionQuery = useQuery({
    queryKey: queryKeys.session,
    queryFn: heliumApi.session,
    enabled: hasTokens,
    staleTime: 60_000,
    retry: (failureCount, error) => !(isApiError(error) && (error.isUnauthorized || error.isForbidden)) && failureCount < 2
  });

  useEffect(() => {
    if (!getAuthTokens() && user) {
      setUser(null);
    }
  }, [hasTokens, user, setUser]);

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

  return deriveSessionStatus({
    hasTokens,
    cachedUser: user,
    fetchedUser: sessionQuery.data,
    isLoading: sessionQuery.isLoading,
    isError: sessionQuery.isError
  });
}
