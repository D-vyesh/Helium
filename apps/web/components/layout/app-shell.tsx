"use client";

import { HeliumMark } from "@/components/brand/helium-mark";
import { CommandPalette } from "@/components/layout/command-palette";
import { NotificationCenter } from "@/components/layout/notification-center";
import { ADMIN_NAV, MOBILE_TABS, NAV_SECTIONS, isActive, type NavItem, type NavSection } from "@/components/layout/nav";
import { Dropdown, DropdownItem, DropdownLabel, DropdownSeparator } from "@/components/ui/dropdown";
import { Sheet } from "@/components/ui/dialog";
import { Tooltip } from "@/components/ui/tooltip";
import { useAuthStore } from "@/features/auth/store";
import { heliumApi } from "@/lib/api/client";
import { canUseAdmin } from "@/lib/auth/roles";
import { queryKeys } from "@/lib/query/keys";
import { cn } from "@/lib/utils/cn";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ChevronsLeft, ChevronsRight, KeyRound, LogOut, Menu, Settings, User } from "lucide-react";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useEffect, useState, type ReactNode } from "react";

const COLLAPSE_KEY = "helium.shell.collapsed";
// The trade terminal needs the width, so the rail starts compact there and remembers its own state.
const TRADE_COLLAPSE_KEY = "helium.shell.collapsed.trade";

export function AppShell({ children }: Readonly<{ children: ReactNode }>) {
  const pathname = usePathname();
  const user = useAuthStore((state) => state.user);
  const [pageCollapsed, setPageCollapsed] = useState(false);
  const [tradeCollapsed, setTradeCollapsed] = useState(true);
  const [moreOpen, setMoreOpen] = useState(false);
  const fullBleed = pathname.startsWith("/trade");
  const collapsed = fullBleed ? tradeCollapsed : pageCollapsed;
  const sections = canUseAdmin(user?.roles) ? [...NAV_SECTIONS, ADMIN_NAV] : NAV_SECTIONS;

  useEffect(() => {
    try {
      setPageCollapsed(window.localStorage.getItem(COLLAPSE_KEY) === "1");
      setTradeCollapsed(window.localStorage.getItem(TRADE_COLLAPSE_KEY) !== "0");
    } catch {
      // Collapsing is cosmetic; ignore blocked storage.
    }
  }, []);

  useEffect(() => setMoreOpen(false), [pathname]);

  const toggleCollapsed = () => {
    const next = !collapsed;
    (fullBleed ? setTradeCollapsed : setPageCollapsed)(next);
    try {
      window.localStorage.setItem(fullBleed ? TRADE_COLLAPSE_KEY : COLLAPSE_KEY, next ? "1" : "0");
    } catch {
      // Collapsing is cosmetic; ignore blocked storage.
    }
  };

  return (
    <div className="min-h-dvh">
      <a
        className="sr-only z-[70] rounded-md bg-pearl px-3 py-2 text-sm font-medium text-[#0b1222] focus:not-sr-only focus:fixed focus:left-3 focus:top-3"
        href="#main"
      >
        Skip to content
      </a>

      {/* Desktop navigation rail */}
      <aside
        aria-label="Primary"
        className={cn(
          "glass fixed inset-y-3 left-3 z-40 hidden flex-col rounded-xl transition-[width] duration-200 lg:flex",
          collapsed ? "w-[68px]" : "w-[232px]"
        )}
      >
        <div className={cn("flex h-16 items-center border-b border-border/70", collapsed ? "justify-center px-0" : "px-4")}>
          <Link aria-label="Helium overview" className="flex items-center gap-2.5 rounded-md" href="/dashboard">
            <HeliumMark className="h-8 w-8 shrink-0" />
            {!collapsed ? <span className="text-[1.05rem] font-semibold tracking-[-0.01em] text-pearl">Helium</span> : null}
          </Link>
        </div>
        <nav className="flex-1 space-y-5 overflow-y-auto px-2 py-4">
          {sections.map((section) => (
            <RailSection collapsed={collapsed} key={section.label} pathname={pathname} section={section} />
          ))}
        </nav>
        <div className="space-y-1 border-t border-border/70 p-2">
          <MarketDataStatus collapsed={collapsed} />
          <button
            aria-label={collapsed ? "Expand navigation" : "Collapse navigation"}
            className={cn(
              "flex h-9 w-full items-center gap-3 rounded-md px-3 text-sm text-mist transition hover:bg-white/[0.06] hover:text-pearl",
              collapsed && "justify-center px-0"
            )}
            onClick={toggleCollapsed}
            type="button"
          >
            {collapsed ? <ChevronsRight aria-hidden className="h-4 w-4" /> : <ChevronsLeft aria-hidden className="h-4 w-4" />}
            {!collapsed ? <span>Collapse</span> : null}
          </button>
        </div>
      </aside>

      <div className={cn("transition-[padding] duration-200", collapsed ? "lg:pl-[84px]" : "lg:pl-[248px]")}>
        <TopBar />
        <main
          className={cn(
            "mx-auto px-3 pb-28 pt-4 sm:px-5 lg:pb-10",
            fullBleed ? "max-w-none lg:px-4" : "max-w-[1440px] lg:px-8 lg:pt-6"
          )}
          id="main"
          tabIndex={-1}
        >
          {children}
        </main>
      </div>

      {/* Phone tab bar */}
      <nav
        aria-label="Primary"
        className="glass fixed inset-x-2 bottom-2 z-40 grid grid-cols-5 rounded-xl px-1 pb-[max(0.25rem,env(safe-area-inset-bottom))] pt-1 lg:hidden"
      >
        {MOBILE_TABS.map((item) => {
          const active = isActive(pathname, item);
          const Icon = item.icon;
          return (
            <Link
              aria-current={active ? "page" : undefined}
              className={cn(
                "relative flex h-14 flex-col items-center justify-center gap-1 rounded-md text-[0.6875rem] font-medium transition",
                active ? "text-pearl" : "text-mist"
              )}
              href={item.href}
              key={item.href}
            >
              {active ? <span aria-hidden className="spectrum-hairline absolute inset-x-5 top-0 h-0.5 rounded-full" /> : null}
              <Icon aria-hidden className="h-5 w-5" />
              {item.label}
            </Link>
          );
        })}
        <button
          className="flex h-14 flex-col items-center justify-center gap-1 rounded-md text-[0.6875rem] font-medium text-mist"
          onClick={() => setMoreOpen(true)}
          type="button"
        >
          <Menu aria-hidden className="h-5 w-5" />
          More
        </button>
      </nav>

      <Sheet onClose={() => setMoreOpen(false)} open={moreOpen} side="left" title="Menu">
        <nav aria-label="All pages" className="space-y-5">
          {sections.map((section) => (
            <RailSection collapsed={false} key={section.label} pathname={pathname} section={section} />
          ))}
        </nav>
        <div className="mt-6 border-t border-border/70 pt-4">
          <MarketDataStatus collapsed={false} />
        </div>
      </Sheet>
    </div>
  );
}

function RailSection({ section, pathname, collapsed }: Readonly<{ section: NavSection; pathname: string; collapsed: boolean }>) {
  return (
    <div>
      {!collapsed ? <p className="mb-1.5 px-3 text-micro font-medium text-mist/70">{section.label}</p> : <div className="mx-auto mb-2 h-px w-6 bg-border" />}
      <ul className="space-y-0.5">
        {section.items.map((item) => (
          <li key={item.href}>
            <RailLink collapsed={collapsed} item={item} pathname={pathname} />
          </li>
        ))}
      </ul>
    </div>
  );
}

function RailLink({ item, pathname, collapsed }: Readonly<{ item: NavItem; pathname: string; collapsed: boolean }>) {
  const active = isActive(pathname, item);
  const Icon = item.icon;
  const link = (
    <Link
      aria-current={active ? "page" : undefined}
      className={cn(
        "relative flex h-9 items-center gap-3 rounded-md px-3 text-sm transition",
        active ? "bg-white/[0.07] font-medium text-pearl shadow-[inset_0_1px_0_rgb(255_255_255/0.06)]" : "text-mist hover:bg-white/[0.04] hover:text-pearl",
        collapsed && "justify-center px-0"
      )}
      href={item.href}
    >
      {active ? <span aria-hidden className="absolute inset-y-2 left-0 w-0.5 rounded-full bg-[linear-gradient(180deg,#5a4bff,#36d6e7,#f7c948,#ff5b5b)]" /> : null}
      <Icon aria-hidden className="h-[1.05rem] w-[1.05rem] shrink-0" />
      {!collapsed ? <span className="truncate">{item.label}</span> : <span className="sr-only">{item.label}</span>}
    </Link>
  );
  return collapsed ? (
    <Tooltip label={item.label} side="right">
      {link}
    </Tooltip>
  ) : (
    link
  );
}

function TopBar() {
  const router = useRouter();
  const queryClient = useQueryClient();
  const user = useAuthStore((state) => state.user);
  const endSession = useAuthStore((state) => state.endSession);
  const logout = useMutation({
    mutationFn: heliumApi.logout,
    onSettled: () => {
      endSession();
      queryClient.clear();
      router.push("/login");
    }
  });
  const initials = (user?.displayName || user?.email || "?").slice(0, 1).toUpperCase();

  return (
    <header className="sticky top-0 z-30 px-3 pt-3 sm:px-5 lg:px-8">
      <div className="glass flex h-14 items-center gap-2 rounded-xl px-2.5 sm:px-3">
        <Link aria-label="Helium overview" className="flex items-center gap-2 rounded-md lg:hidden" href="/dashboard">
          <HeliumMark className="h-8 w-8" />
        </Link>
        <div className="min-w-0 flex-1">
          <CommandPalette />
        </div>
        <NotificationCenter />
        <Dropdown
          label={
            <>
              <span aria-hidden className="grid h-6 w-6 place-items-center rounded-full bg-[linear-gradient(135deg,#3d8bff,#5a4bff)] text-[0.6875rem] font-semibold text-white">
                {initials}
              </span>
              {/* Named by its content (not aria-label) so the accessible name always contains the visible name. */}
              <span className="hidden max-w-[160px] truncate md:inline">{user?.displayName || user?.email || "Account"}</span>
              <span className="sr-only max-md:hidden">, account menu</span>
              <span className="sr-only md:hidden">Account menu</span>
            </>
          }
          triggerClassName="h-9 border-transparent bg-transparent px-1.5 hover:bg-white/[0.06] md:px-2.5"
        >
          {user?.email ? <DropdownLabel>{user.email}</DropdownLabel> : null}
          <DropdownItem onClick={() => router.push("/settings")}>
            <User aria-hidden />
            Profile and security
          </DropdownItem>
          <DropdownItem onClick={() => router.push("/settings?tab=api-keys")}>
            <KeyRound aria-hidden />
            API keys
          </DropdownItem>
          <DropdownItem onClick={() => router.push("/settings?tab=preferences")}>
            <Settings aria-hidden />
            Preferences
          </DropdownItem>
          <DropdownSeparator />
          <DropdownItem onClick={() => logout.mutate()} tone="danger">
            <LogOut aria-hidden />
            Log out
          </DropdownItem>
        </Dropdown>
      </div>
    </header>
  );
}

/** Real market-data stream health (GET /markets/status), not a static badge. */
function MarketDataStatus({ collapsed }: Readonly<{ collapsed: boolean }>) {
  const status = useQuery({
    queryKey: queryKeys.marketStreamStatus,
    queryFn: heliumApi.marketStreamStatus,
    refetchInterval: 30_000
  });
  const live = Boolean(status.data?.connected);
  const label = status.isError ? "Market data unavailable" : !status.data ? "Checking market data" : live ? "Market data live" : "Market data reconnecting";
  const dot = (
    <span aria-hidden className="relative flex h-2 w-2">
      {live ? <span className="absolute inline-flex h-full w-full animate-ping rounded-full bg-buy/60 [animation-duration:2.4s]" /> : null}
      <span className={cn("relative inline-flex h-2 w-2 rounded-full", live ? "bg-buy" : status.isError ? "bg-sell" : "bg-warning")} />
    </span>
  );
  if (collapsed) {
    return (
      <Tooltip label={label} side="right">
        <div className="flex h-9 items-center justify-center" role="status">
          {dot}
          <span className="sr-only">{label}</span>
        </div>
      </Tooltip>
    );
  }
  return (
    <div className="flex h-9 items-center gap-2.5 px-3 text-xs text-mist" role="status">
      {dot}
      <span className="truncate">{label}</span>
    </div>
  );
}

export function PageHeader({
  title,
  detail,
  actions,
  className
}: Readonly<{ title: string; detail?: ReactNode; actions?: ReactNode; className?: string }>) {
  return (
    <section className={cn("mb-6 flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between", className)}>
      <div className="min-w-0">
        <h1 className="text-display-md text-pearl text-balance">{title}</h1>
        {detail ? <p className="mt-1.5 max-w-2xl text-sm text-mist text-pretty">{detail}</p> : null}
      </div>
      {actions ? <div className="flex shrink-0 flex-wrap gap-2">{actions}</div> : null}
    </section>
  );
}
