import { ScrollRegion } from "@/components/ui/scroll-region";
import { ButtonLink } from "@/components/ui/button";
import { MarketTable } from "@/features/market-data/components/market-table";
import { HeroCell } from "@/features/marketing/components/hero-cell";
import { TerminalPreview } from "@/features/marketing/components/terminal-preview";
import { KeyRound, MailCheck, ScrollText, ShieldCheck, UserCheck } from "lucide-react";
import type { Metadata } from "next";
import type { ReactNode } from "react";

export const metadata: Metadata = {
  title: { absolute: "Helium: spot crypto trading with every balance accounted for" },
  description:
    "Trade major coins against USDT on live order books, with two-step sign-in, email-confirmed withdrawals and a double-entry ledger behind every balance."
};

const SAFEGUARDS = [
  {
    icon: ShieldCheck,
    title: "Two-step verification",
    body: "Add an authenticator app and every login asks for a 6-digit code. Backup codes cover a lost phone."
  },
  {
    icon: MailCheck,
    title: "Withdrawals confirmed by email",
    body: "A withdrawal waits until you open the link we email you, and enter your authenticator code if two-step is on."
  },
  {
    icon: UserCheck,
    title: "Reviewed before they're sent",
    body: "Our operations team approves each withdrawal before it's broadcast to the network."
  },
  {
    icon: ScrollText,
    title: "A ledger you can check",
    body: "Every balance is a double-entry ledger record. For each asset, the API reports what we owe customers and a Merkle root of the balances behind it."
  }
] as const;

const SIGNING_SAMPLE = `const timestamp = new Date().toISOString();
const bodyHash = sha256Hex(body);
const canonical = [method, path, query, timestamp, bodyHash].join("\\n");
const secret = apiKey.slice(apiKey.indexOf(".") + 1);

await fetch(HELIUM_API + path, {
  method,
  body,
  headers: {
    "X-API-Key": apiKey,
    "X-API-Timestamp": timestamp,
    "X-API-Body-SHA256": bodyHash,
    "X-API-Signature": hmacSha256Hex(secret, canonical),
    "X-API-Nonce": crypto.randomUUID()
  }
});`;

export default function HomePage() {
  return (
    <>
      {/* Hero */}
      <section className="relative overflow-hidden">
        <div
          aria-hidden
          className="pointer-events-none absolute inset-0"
          style={{ background: "radial-gradient(40% 50% at 78% 40%, rgb(61 139 255 / 0.10), transparent 70%), radial-gradient(30% 40% at 88% 70%, rgb(247 201 72 / 0.06), transparent 70%)" }}
        />
        <div className="relative mx-auto grid max-w-[1200px] items-center gap-12 px-5 pb-20 pt-12 sm:px-8 lg:grid-cols-[minmax(0,1.05fr)_minmax(0,0.95fr)] lg:pb-28 lg:pt-20">
          <div className="max-w-xl">
            <h1 className="text-[2.5rem] font-semibold leading-[1.05] tracking-[-0.035em] text-pearl text-balance sm:text-display-xl">
              Spot crypto trading with every balance accounted for.
            </h1>
            <p className="mt-6 max-w-lg text-[1.0625rem] leading-relaxed text-mist text-pretty">
              Live order books on major coins against USDT, two-step sign-in, and a double-entry ledger reconciled against the blockchain behind
              every balance.
            </p>
            <div className="mt-9 flex flex-wrap gap-3">
              <ButtonLink href="/signup" size="lg">
                Create account
              </ButtonLink>
              <ButtonLink href="#markets" size="lg" variant="secondary">
                See live markets
              </ButtonLink>
            </div>
          </div>
          <HeroCell className="w-full max-w-[520px] justify-self-center lg:justify-self-end" />
        </div>
      </section>

      {/* Markets */}
      <Section
        description="Prices refresh every few seconds. Choose a pair to open it in the terminal."
        id="markets"
        title="Live markets"
      >
        <MarketTable />
      </Section>

      {/* Terminal */}
      <Section
        action={
          <ButtonLink href="/trade" variant="secondary">
            Open the terminal
          </ButtonLink>
        }
        description="Watch the book move in real time, click a price to fill the order ticket, and keep an eye on open orders without leaving the page."
        id="terminal"
        title="Chart, order book and order ticket on one screen"
      >
        <TerminalPreview />
      </Section>

      {/* Security */}
      <Section description="These are on for every account, or one switch away." id="security" title="Safeguards for your account and your funds">
        <dl className="grid gap-px overflow-hidden rounded-lg border border-white/[0.06] bg-white/[0.06] sm:grid-cols-2">
          {SAFEGUARDS.map(({ icon: Icon, title, body }) => (
            <div className="bg-canvas/95 p-6 sm:p-7" key={title}>
              <dt className="flex items-center gap-3 text-[0.9375rem] font-medium text-pearl">
                <Icon aria-hidden className="h-[18px] w-[18px] text-ion" />
                {title}
              </dt>
              <dd className="mt-2.5 max-w-md text-sm leading-relaxed text-mist">{body}</dd>
            </div>
          ))}
        </dl>
      </Section>

      {/* API */}
      <Section id="api" title="Automate with signed API keys">
        <div className="grid gap-10 lg:grid-cols-[minmax(0,0.9fr)_minmax(0,1.1fr)] lg:items-start">
          <div className="max-w-md space-y-5 text-sm leading-relaxed text-mist">
            <p>
              Create keys with read, trade or withdraw scopes, limit each one to the IP addresses you choose, and sign every request with
              HMAC-SHA256.
            </p>
            <ul className="space-y-3">
              <ApiPoint>A timestamp window and one-time nonce stop replayed requests.</ApiPoint>
              <ApiPoint>Keys expire after 90 days, and you can rotate or revoke one at any time.</ApiPoint>
              <ApiPoint>The secret is shown once, when you create the key. We only store a hash.</ApiPoint>
            </ul>
            <ButtonLink href="/settings?tab=api-keys" variant="secondary">
              <KeyRound aria-hidden className="h-4 w-4" />
              Manage API keys
            </ButtonLink>
          </div>
          <figure className="panel-raised overflow-hidden rounded-lg">
            <figcaption className="flex items-center justify-between border-b border-white/[0.06] px-4 py-2.5 text-xs text-mist">
              <span>Signing a request</span>
              <span className="font-mono">JavaScript</span>
            </figcaption>
            <ScrollRegion as="pre" className="overflow-x-auto p-4 text-[0.8125rem] leading-6" label="Example signed API request">
              <code className="font-mono text-pearl/90">{SIGNING_SAMPLE}</code>
            </ScrollRegion>
          </figure>
        </div>
      </Section>

      {/* Closing call to action */}
      <section className="mx-auto max-w-[1200px] px-5 pb-24 sm:px-8">
        <div className="panel-raised relative overflow-hidden rounded-xl px-7 py-12 sm:px-12">
          <div aria-hidden className="spectrum-hairline absolute inset-x-0 top-0 h-px opacity-80" />
          <div className="flex flex-col gap-6 md:flex-row md:items-center md:justify-between">
            <div>
              <h2 className="text-title-lg font-semibold text-pearl sm:text-display-md">Open an account in a couple of minutes.</h2>
              <p className="mt-2 text-sm text-mist">All you need is an email address. Verify it, then add two-step verification from Settings.</p>
            </div>
            <ButtonLink className="shrink-0" href="/signup" size="lg">
              Create account
            </ButtonLink>
          </div>
        </div>
      </section>
    </>
  );
}

function Section({
  id,
  title,
  description,
  action,
  children
}: Readonly<{ id: string; title: string; description?: string; action?: ReactNode; children: ReactNode }>) {
  return (
    <section aria-labelledby={`${id}-title`} className="mx-auto max-w-[1200px] scroll-mt-20 px-5 pb-24 sm:px-8" id={id}>
      <div className="mb-8 flex flex-col gap-4 md:flex-row md:items-end md:justify-between">
        <div className="max-w-2xl">
          <h2 className="text-display-md font-semibold tracking-[-0.025em] text-pearl text-balance" id={`${id}-title`}>
            {title}
          </h2>
          {description ? <p className="mt-3 text-[0.9375rem] leading-relaxed text-mist text-pretty">{description}</p> : null}
        </div>
        {action}
      </div>
      {children}
    </section>
  );
}

function ApiPoint({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <li className="flex gap-3">
      <span aria-hidden className="mt-[0.55rem] h-1 w-1 shrink-0 rounded-full bg-ion" />
      <span>{children}</span>
    </li>
  );
}
