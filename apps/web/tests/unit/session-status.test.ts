import { describe, expect, it } from "vitest";
import { deriveSessionStatus } from "@/features/auth/use-session-status";
import type { SessionUser } from "@/lib/api/types";

const sampleUser: SessionUser = {
  id: "user-1",
  email: "trader@example.com",
  displayName: "Trader",
  status: "ACTIVE",
  emailVerified: true,
  mfaEnabled: false,
  roles: ["USER"],
  createdAt: "2026-01-01T00:00:00Z"
};

describe("deriveSessionStatus", () => {
  it("treats visitors without tokens as signed out even if a stale profile is cached", () => {
    const status = deriveSessionStatus({
      hasTokens: false,
      cachedUser: sampleUser,
      fetchedUser: undefined,
      isLoading: false,
      isError: false
    });
    expect(status.isAuthenticated).toBe(false);
    expect(status.isConfirmed).toBe(false);
    expect(status.isChecking).toBe(false);
    expect(status.user).toBeNull();
  });

  it("hides signed-out actions immediately when tokens exist and session validation is in flight", () => {
    const status = deriveSessionStatus({
      hasTokens: true,
      cachedUser: null,
      fetchedUser: undefined,
      isLoading: true,
      isError: false
    });
    expect(status.isAuthenticated).toBe(true);
    expect(status.isChecking).toBe(true);
    expect(status.isConfirmed).toBe(false);
  });

  it("confirms session once /auth/me resolves", () => {
    const status = deriveSessionStatus({
      hasTokens: true,
      cachedUser: null,
      fetchedUser: sampleUser,
      isLoading: false,
      isError: false
    });
    expect(status.isAuthenticated).toBe(true);
    expect(status.isConfirmed).toBe(true);
    expect(status.isChecking).toBe(false);
    expect(status.user).toEqual(sampleUser);
  });

  it("falls back to signed out if validation fails without a confirmed session", () => {
    const status = deriveSessionStatus({
      hasTokens: true,
      cachedUser: sampleUser,
      fetchedUser: undefined,
      isLoading: false,
      isError: true
    });
    expect(status.isAuthenticated).toBe(false);
    expect(status.isConfirmed).toBe(false);
    expect(status.isChecking).toBe(false);
  });
});
