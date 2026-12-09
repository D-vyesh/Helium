import { LoginForm } from "@/features/auth/components/auth-forms";
import { Suspense } from "react";

export const metadata = { title: "Log in" };

export default function LoginPage() {
  return (
    <Suspense>
      <LoginForm />
    </Suspense>
  );
}
