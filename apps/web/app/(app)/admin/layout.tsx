import { ProtectedRoute } from "@/components/layout/protected-route";
import { ADMIN_ROLES } from "@/lib/auth/roles";
import type { ReactNode } from "react";

export default function AdminLayout({ children }: Readonly<{ children: ReactNode }>) {
  return <ProtectedRoute roles={ADMIN_ROLES}>{children}</ProtectedRoute>;
}
