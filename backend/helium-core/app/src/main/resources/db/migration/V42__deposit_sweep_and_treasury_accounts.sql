-- V42: Deposit consolidation / sweeping policies, batches, gas topups, and hot/cold treasury policy.

create table if not exists wallet_hot_cold_policies (
    id uuid primary key,
    asset_code varchar(32) not null references wallet_assets(code),
    network_code varchar(40) not null references wallet_blockchain_networks(network_code),
    hot_address varchar(160) not null,
    cold_address varchar(160) not null,
    max_hot_balance numeric(38, 18) not null,
    target_hot_balance numeric(38, 18) not null,
    min_gas_reserve numeric(38, 18) not null default 0,
    sweep_enabled boolean not null default false,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint uk_wallet_hot_cold_policies_asset_network unique (asset_code, network_code),
    constraint ck_wallet_hot_cold_asset_upper check (asset_code = upper(asset_code)),
    constraint ck_wallet_hot_cold_network_upper check (network_code = upper(network_code)),
    constraint ck_wallet_hot_cold_balances check (
        max_hot_balance >= target_hot_balance
        and target_hot_balance >= 0
        and min_gas_reserve >= 0
    )
);

create table if not exists wallet_sweep_batches (
    id uuid primary key,
    asset_code varchar(32) not null references wallet_assets(code),
    network_code varchar(40) not null references wallet_blockchain_networks(network_code),
    destination_address varchar(160) not null,
    tx_hash varchar(160),
    total_amount numeric(38, 18) not null,
    gas_fee_paid numeric(38, 18),
    status varchar(30) not null,
    error_reason varchar(500),
    created_at timestamptz not null,
    broadcasted_at timestamptz,
    confirmed_at timestamptz,
    version bigint not null default 0,
    constraint ck_wallet_sweep_batches_asset_upper check (asset_code = upper(asset_code)),
    constraint ck_wallet_sweep_batches_network_upper check (network_code = upper(network_code)),
    constraint ck_wallet_sweep_batches_total_positive check (total_amount > 0),
    constraint ck_wallet_sweep_batches_status check (status in ('PENDING', 'BROADCASTED', 'CONFIRMED', 'FAILED'))
);

create index if not exists ix_wallet_sweep_batches_status
    on wallet_sweep_batches(status, created_at asc);

create table if not exists wallet_sweep_items (
    id uuid primary key,
    batch_id uuid not null references wallet_sweep_batches(id),
    deposit_id uuid not null references wallet_deposits(id),
    source_address varchar(160) not null,
    amount numeric(38, 18) not null,
    status varchar(30) not null,
    constraint uk_wallet_sweep_items_deposit unique (deposit_id),
    constraint ck_wallet_sweep_items_amount check (amount > 0),
    constraint ck_wallet_sweep_items_status check (status in ('PENDING', 'SWEPT', 'FAILED'))
);

create table if not exists wallet_gas_topups (
    id uuid primary key,
    network_code varchar(40) not null references wallet_blockchain_networks(network_code),
    source_address varchar(160) not null,
    destination_address varchar(160) not null,
    asset_code varchar(32) not null references wallet_assets(code),
    amount numeric(38, 18) not null,
    tx_hash varchar(160),
    status varchar(30) not null,
    error_reason varchar(500),
    created_at timestamptz not null,
    confirmed_at timestamptz,
    constraint ck_wallet_gas_topups_amount check (amount > 0),
    constraint ck_wallet_gas_topups_status check (status in ('PENDING', 'BROADCASTED', 'CONFIRMED', 'FAILED'))
);

create index if not exists ix_wallet_gas_topups_dest_status
    on wallet_gas_topups(network_code, destination_address, status);
