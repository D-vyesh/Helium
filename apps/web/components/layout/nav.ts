import {
  ArrowLeftRight,
  BarChart3,
  CandlestickChart,
  ClipboardList,
  History,
  KeyRound,
  LayoutDashboard,
  Scale,
  Settings,
  ShieldCheck,
  Wallet,
  type LucideIcon
} from "lucide-react";

export type NavItem = {
  href: string;
  label: string;
  icon: LucideIcon;
  /** Extra path prefixes that should mark this item active. */
  match?: string[];
};

export type NavSection = { label: string; items: NavItem[] };

export const NAV_SECTIONS: NavSection[] = [
  {
    label: "Trade",
    items: [
      { href: "/dashboard", label: "Overview", icon: LayoutDashboard },
      { href: "/markets", label: "Markets", icon: BarChart3 },
      { href: "/trade", label: "Trade", icon: CandlestickChart },
      { href: "/convert", label: "Convert", icon: ArrowLeftRight }
    ]
  },
  {
    label: "Assets",
    items: [
      { href: "/wallet", label: "Wallet", icon: Wallet, match: ["/wallet"] },
      { href: "/orders/open", label: "Orders", icon: ClipboardList, match: ["/orders"] },
      { href: "/trades/history", label: "Trade history", icon: History, match: ["/trades"] }
    ]
  },
  {
    label: "Account",
    items: [
      { href: "/settings", label: "Settings", icon: Settings },
      { href: "/settings?tab=api-keys", label: "API keys", icon: KeyRound }
    ]
  }
];

export const ADMIN_NAV: NavSection = {
  label: "Operations",
  items: [
    { href: "/admin", label: "Admin", icon: ShieldCheck },
    { href: "/admin/reconciliation", label: "Reconciliation", icon: Scale }
  ]
};

/** Bottom tab bar on phones: the four most used destinations plus "More". */
export const MOBILE_TABS: NavItem[] = [
  { href: "/dashboard", label: "Home", icon: LayoutDashboard },
  { href: "/markets", label: "Markets", icon: BarChart3 },
  { href: "/trade", label: "Trade", icon: CandlestickChart },
  { href: "/wallet", label: "Wallet", icon: Wallet, match: ["/wallet"] }
];

export function isActive(pathname: string, item: NavItem) {
  const path = item.href.split("?")[0];
  if (item.href.includes("?")) {
    // Query-addressed items (API keys tab) never claim the route on their own.
    return false;
  }
  if (pathname === path) return true;
  return Boolean(item.match?.some((prefix) => pathname.startsWith(prefix)));
}
