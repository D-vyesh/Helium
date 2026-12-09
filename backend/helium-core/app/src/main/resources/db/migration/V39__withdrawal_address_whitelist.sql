-- V39: Withdrawal address allowlist.
--
-- A user can keep a list of destination addresses and switch on enforcement, after which withdrawals
-- may only go to an address on the list. A new address only becomes usable 24 hours after it was
-- added (active_from), and switching enforcement off only takes effect 24 hours later
-- (disable_effective_at), so a stolen session cannot add an address and withdraw to it at once.

create table wallet_withdrawal_whitelist_entries (
    id uuid primary key,
    user_id uuid not null,
    asset_code varchar(32) not null references wallet_assets(code),
    network_code varchar(40) not null references wallet_blockchain_networks(network_code),
    address varchar(160) not null,
    memo varchar(120),
    label varchar(80),
    created_at timestamptz not null,
    active_from timestamptz not null,
    removed_at timestamptz,
    constraint ck_wallet_whitelist_entries_active_from check (active_from >= created_at),
    constraint ck_wallet_whitelist_entries_removed check (removed_at is null or removed_at >= created_at)
);

-- One live entry per destination; removed entries are kept for the audit trail.
create unique index uk_wallet_whitelist_entries_live
    on wallet_withdrawal_whitelist_entries (user_id, network_code, address, coalesce(memo, ''))
    where removed_at is null;

create index ix_wallet_whitelist_entries_user
    on wallet_withdrawal_whitelist_entries (user_id, created_at)
    where removed_at is null;

create table wallet_withdrawal_whitelist_settings (
    user_id uuid primary key,
    enforced boolean not null,
    disable_effective_at timestamptz,
    updated_at timestamptz not null,
    version bigint not null default 0,
    constraint ck_wallet_whitelist_settings_disable check (disable_effective_at is null or enforced)
);

alter table wallet_audit_events drop constraint if exists ck_wallet_audit_events_type;
alter table wallet_audit_events
    add constraint ck_wallet_audit_events_type check (
        event_type in (
            'ASSET_REGISTERED',
            'NETWORK_REGISTERED',
            'DEPOSIT_ADDRESS_ASSIGNED',
            'DEPOSIT_DETECTED',
            'DEPOSIT_CONFIRMATIONS_UPDATED',
            'DEPOSIT_POSTED',
            'DEPOSIT_REORGED',
            'WITHDRAWAL_REQUESTED',
            'WITHDRAWAL_EMAIL_CONFIRMATION_ISSUED',
            'WITHDRAWAL_EMAIL_CONFIRMED',
            'WITHDRAWAL_MFA_CONFIRMED',
            'WITHDRAWAL_QUEUED',
            'WITHDRAWAL_QUEUE_TRANSITIONED',
            'WITHDRAWAL_APPROVED',
            'WITHDRAWAL_REJECTED',
            'WITHDRAWAL_BROADCAST_RECORDED',
            'WITHDRAWAL_BROADCAST_SUBMITTED',
            'WITHDRAWAL_BROADCAST_FAILED',
            'WITHDRAWAL_CONFIRMATIONS_UPDATED',
            'WITHDRAWAL_CONFIRMATION_FAILED',
            'WITHDRAWAL_REORG_DETECTED',
            'WITHDRAWAL_CHAIN_REVIEW_REQUIRED',
            'WITHDRAWAL_STUCK_TRANSACTION_DETECTED',
            'WITHDRAWAL_CONFIRMED',
            'DEPOSIT_CHAIN_REVIEW_REQUIRED',
            'RPC_PROVIDER_DISAGREEMENT',
            'DEEP_REORG_DETECTED',
            'BLOCKCHAIN_INCIDENT_ACKNOWLEDGED',
            'BLOCKCHAIN_INCIDENT_RESOLVED',
            'CUSTODY_KEY_ROTATED',
            'CUSTODY_SIGNING_STARTED',
            'CUSTODY_SIGNING_SUCCEEDED',
            'CUSTODY_SIGNING_FAILED',
            'CHAIN_MONITOR_UPDATED',
            'RECONCILIATION_CHECKED',
            'WITHDRAWAL_WHITELIST_ENTRY_ADDED',
            'WITHDRAWAL_WHITELIST_ENTRY_REMOVED',
            'WITHDRAWAL_WHITELIST_ENFORCEMENT_CHANGED',
            'WITHDRAWAL_SANCTIONS_BLOCKED'
        )
    );
