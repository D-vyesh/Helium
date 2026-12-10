-- V40: HD wallet network profiles, derivation schemes, pre-allocated Ed25519 deposit pool, and token network metadata.

alter table wallet_blockchain_networks
    add column if not exists network_family varchar(20),
    add column if not exists expected_chain_id varchar(128),
    add column if not exists token_contract_address varchar(160),
    add column if not exists token_decimals integer,
    add column if not exists sweep_enabled boolean not null default false,
    add column if not exists min_sweep_amount numeric(38, 18) not null default 0,
    add column if not exists explorer_tx_url_template varchar(255);

update wallet_blockchain_networks
set network_family = case
        when network_code like 'BTC%' then 'BTC'
        when network_code like 'ETH%' or network_code like '%ERC20%' then 'ETH'
        when network_code like 'SOL%' or network_code like '%SPL%' then 'SOL'
        else asset_code
    end
where network_family is null;

alter table wallet_blockchain_networks
    alter column network_family set not null;

alter table wallet_blockchain_networks
    drop constraint if exists ck_wallet_blockchain_networks_family,
    drop constraint if exists ck_wallet_blockchain_networks_token_decimals,
    drop constraint if exists ck_wallet_blockchain_networks_min_sweep;

alter table wallet_blockchain_networks
    add constraint ck_wallet_blockchain_networks_family check (network_family in ('BTC', 'ETH', 'SOL')),
    add constraint ck_wallet_blockchain_networks_token_decimals check (token_decimals is null or token_decimals between 0 and 18),
    add constraint ck_wallet_blockchain_networks_min_sweep check (min_sweep_amount >= 0);

update wallet_blockchain_networks
set min_sweep_amount = case network_code
        when 'BTC' then 0.000200000000000000
        when 'ETH' then 0.005000000000000000
        when 'SOL' then 0.050000000000000000
        else min_sweep_amount
    end,
    explorer_tx_url_template = case network_code
        when 'BTC' then 'https://mempool.space/tx/{txHash}'
        when 'ETH' then 'https://etherscan.io/tx/{txHash}'
        when 'SOL' then 'https://solscan.io/tx/{txHash}'
        else explorer_tx_url_template
    end
where network_code in ('BTC', 'ETH', 'SOL');

insert into wallet_assets (code, name, scale, deposit_enabled, withdrawal_enabled, created_at, updated_at)
values ('USDT', 'Tether USD', 6, true, true, now(), now())
on conflict (code) do update
    set scale = excluded.scale,
        updated_at = excluded.updated_at;

insert into wallet_blockchain_networks (
    network_code, asset_code, display_name, required_confirmations,
    deposit_enabled, withdrawal_enabled, minimum_withdrawal, withdrawal_fee,
    network_family, token_contract_address, token_decimals,
    sweep_enabled, min_sweep_amount, explorer_tx_url_template,
    created_at, updated_at
)
values
    (
        'USDT_ERC20', 'USDT', 'Tether USD (ERC-20)', 12,
        false, false, 10.000000000000000000, 5.000000000000000000,
        'ETH', '0xdAC17F958D2ee523a2206206994597C13D831ec7', 6,
        false, 25.000000000000000000, 'https://etherscan.io/tx/{txHash}',
        now(), now()
    ),
    (
        'USDT_SPL', 'USDT', 'Tether USD (Solana SPL)', 32,
        false, false, 5.000000000000000000, 1.000000000000000000,
        'SOL', 'Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB', 6,
        false, 10.000000000000000000, 'https://solscan.io/tx/{txHash}',
        now(), now()
    )
on conflict (network_code) do update
    set network_family = excluded.network_family,
        token_contract_address = coalesce(wallet_blockchain_networks.token_contract_address, excluded.token_contract_address),
        token_decimals = coalesce(wallet_blockchain_networks.token_decimals, excluded.token_decimals),
        explorer_tx_url_template = coalesce(wallet_blockchain_networks.explorer_tx_url_template, excluded.explorer_tx_url_template),
        updated_at = excluded.updated_at;

alter table hd_wallet_chains
    add column if not exists derivation_scheme varchar(40),
    add column if not exists btc_network_params varchar(20) not null default 'MAINNET',
    add column if not exists watch_wallet_name varchar(80);

update hd_wallet_chains
set derivation_scheme = case
        when network_code like 'BTC%' then 'BIP84_P2WPKH'
        when network_code like 'ETH%' or network_code like '%ERC20%' then 'BIP44_EVM'
        else 'SLIP10_ED25519'
    end
where derivation_scheme is null;

alter table hd_wallet_chains
    alter column derivation_scheme set not null;

alter table hd_wallet_chains
    drop constraint if exists ck_hd_wallet_chains_derivation_scheme,
    drop constraint if exists ck_hd_wallet_chains_btc_network;

alter table hd_wallet_chains
    add constraint ck_hd_wallet_chains_derivation_scheme
        check (derivation_scheme in ('BIP84_P2WPKH', 'BIP44_EVM', 'SLIP10_ED25519')),
    add constraint ck_hd_wallet_chains_btc_network
        check (btc_network_params in ('MAINNET', 'TESTNET3', 'REGTEST'));

alter table wallet_deposit_addresses
    add column if not exists derivation_index integer,
    add column if not exists key_alias varchar(160),
    add column if not exists custody_provider varchar(80);

create table if not exists wallet_deposit_address_pool (
    id uuid primary key,
    network_code varchar(40) not null references wallet_blockchain_networks(network_code),
    address varchar(160) not null,
    key_alias varchar(160) not null,
    key_version varchar(80) not null default 'v1',
    custody_provider varchar(80) not null,
    derivation_index integer,
    allocated_user_id uuid,
    allocated_at timestamptz,
    created_at timestamptz not null default now(),
    constraint uk_wallet_deposit_address_pool_network_addr unique (network_code, address),
    constraint ck_wallet_deposit_address_pool_network_upper check (network_code = upper(network_code))
);

create index if not exists ix_wallet_deposit_address_pool_unallocated
    on wallet_deposit_address_pool(network_code, created_at asc)
    where allocated_user_id is null;
