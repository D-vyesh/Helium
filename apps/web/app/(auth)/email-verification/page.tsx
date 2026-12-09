import { EmailVerificationForm } from "@/features/auth/components/auth-forms";
import { Suspense } from "react";

export const metadata = { title: "Verify email" };

export default function EmailVerificationPage() {
  return (
    <Suspense>
      <EmailVerificationForm />
    </Suspense>
  );
}
