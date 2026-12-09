/** Backend operator roles (auth-user Role enum) that may open the admin workspace. */
export const ADMIN_ROLES = ["ADMIN", "TREASURY_ADMIN", "SECURITY_ADMIN", "COMPLIANCE_OFFICER", "AUDITOR", "RISK_MANAGER"] as const;

export function canUseAdmin(roles: readonly string[] | undefined | null) {
  return Boolean(roles?.some((role) => (ADMIN_ROLES as readonly string[]).includes(role)));
}
