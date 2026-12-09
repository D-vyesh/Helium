import { AdminOverview } from "@/features/admin/components/admin-overview";
import { LoginForm } from "@/features/auth/components/auth-forms";
import { MarketTable } from "@/features/market-data/components/market-table";
import { SettingsPanel } from "@/features/settings/components/settings-panels";
import { TradingTerminal } from "@/features/trading/components/trading-terminal";
import { WalletOverview } from "@/features/wallet/components/wallet-panels";

const componentContracts = {
  AdminOverview,
  WalletOverview,
  LoginForm,
  MarketTable,
  SettingsPanel,
  TradingTerminal,
} satisfies Record<string, () => React.ReactNode>;

void componentContracts;
