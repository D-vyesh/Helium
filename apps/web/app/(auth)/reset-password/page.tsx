import { ResetPasswordForm } from "@/features/auth/components/auth-forms";
import { Suspense } from "react";

export const metadata = { title: "Choose a new password" };

export default function ResetPasswordPage() {
  return (
    <Suspense>
      <ResetPasswordForm />
    </Suspense>
  );
}
