-- V41: Withdrawal rebuilds, concurrency locks (ETH nonce, BTC UTXO, SOL durable nonce), failure recovery, and audit alignment.

alter table wallet_unsigned_transactions
    add column if not exists attempt_version integer not null default 1,
    add column if not exists active boolean not null default true,
    add column if not exists durable_nonce_account varchar(64);

alter table wallet_unsigned_transactions
    drop constraint if exists uk_wallet_unsigned_transactions_withdrawal,
    drop constraint if exists ck_wallet_unsigned_transactions_btc,
    drop constraint if exists ck_wallet_unsigned_transactions_eth,
    drop constraint if exists ck_wallet_unsigned_transactions_sol;

drop index if exists uk_wallet_unsigned_transactions_active_withdrawal;
create unique index uk_wallet_unsigned_transactions_active_withdrawal
    on wallet_unsigned_transactions(withdrawal_id)
    where active = true;

alter table wallet_unsigned_transactions
    add constraint uk_wallet_unsigned_transactions_withdrawal_attempt unique (withdrawal_id, attempt_version),
    add constraint ck_wallet_unsigned_transactions_format check (
        format in ('PSBT', 'EIP1559_JSON', 'ERC20_EIP1559_JSON', 'SOLANA_V0', 'SPL_SOLANA_V0')
    ),
    add constraint ck_wallet_unsigned_transactions_payload_shape check (
        (format = 'PSBT' and psbt is not null and nonce is null and recent_blockhash is null)
        or (format in ('EIP1559_JSON', 'ERC20_EIP1559_JSON') and psbt is null and nonce is not null and recent_blockhash is null)
        or (format in ('SOLANA_V0', 'SPL_SOLANA_V0') and psbt is null and nonce is null and (recent_blockhash is not null or durable_nonce_account is not null))
    );

alter table wallet_signed_transactions
    add column if not exists attempt_version integer not null default 1,
    add column if not exists active boolean not null default true;

alter table wallet_signed_transactions
    drop constraint if exists uk_wallet_signed_transactions_withdrawal;

drop index if exists uk_wallet_signed_transactions_active_withdrawal;
create unique index uk_wallet_signed_transactions_active_withdrawal
    on wallet_signed_transactions(withdrawal_id)
    where active = true;

alter table wallet_signed_transactions
    add constraint uk_wallet_signed_transactions_withdrawal_attempt unique (withdrawal_id, attempt_version);

alter table wallet_blockchain_broadcasts
    drop constraint if exists ck_wallet_blockchain_broadcasts_status,
    drop constraint if exists ck_wallet_blockchain_broadcasts_success_tx;

alter table wallet_blockchain_broadcasts
    add constraint ck_wallet_blockchain_broadcasts_status
        check (status in ('BROADCASTED', 'FAILED', 'SUPERSEDED')),
    add constraint ck_wallet_blockchain_broadcasts_success_tx check (
        (status = 'BROADCASTED' and tx_hash is not null and broadcasted_at is not null and error_reason is null)
        or (status = 'SUPERSEDED' and tx_hash is not null and broadcasted_at is not null)
        or (status = 'FAILED' and tx_hash is null and error_reason is not null)
    );

create table if not exists wallet_eth_nonce_leases (
    id uuid primary key,
    source_address varchar(160) not null,
    chain_id bigint not null,
    nonce bigint not null,
    withdrawal_id uuid references wallet_withdrawals(id),
    sweep_batch_id uuid,
    status varchar(30) not null,
    tx_hash varchar(160),
    leased_at timestamptz not null,
    expires_at timestamptz,
    released_at timestamptz,
    constraint ck_wallet_eth_nonce_leases_status check (status in ('LEASED', 'BROADCASTED', 'CONFIRMED', 'REPLACED', 'RELEASED')),
    constraint ck_wallet_eth_nonce_leases_nonce check (nonce >= 0)
);

create unique index if not exists uk_wallet_eth_nonce_leases_active
    on wallet_eth_nonce_leases(source_address, chain_id, nonce)
    where status in ('LEASED', 'BROADCASTED', 'CONFIRMED');

create index if not exists ix_wallet_eth_nonce_leases_withdrawal
    on wallet_eth_nonce_leases(withdrawal_id);

create table if not exists wallet_btc_utxo_locks (
    id uuid primary key,
    network_code varchar(40) not null references wallet_blockchain_networks(network_code),
    txid varchar(128) not null,
    vout integer not null,
    amount_satoshi bigint not null,
    locked_by_withdrawal_id uuid references wallet_withdrawals(id),
    sweep_batch_id uuid,
    locked_at timestamptz not null,
    released_at timestamptz,
    constraint ck_wallet_btc_utxo_locks_vout check (vout >= 0),
    constraint ck_wallet_btc_utxo_locks_amount check (amount_satoshi > 0)
);

create unique index if not exists uk_wallet_btc_utxo_locks_active
    on wallet_btc_utxo_locks(network_code, txid, vout)
    where released_at is null;

create index if not exists ix_wallet_btc_utxo_locks_withdrawal
    on wallet_btc_utxo_locks(locked_by_withdrawal_id)
    where released_at is null;

create table if not exists wallet_sol_durable_nonces (
    id uuid primary key,
    network_code varchar(40) not null references wallet_blockchain_networks(network_code),
    nonce_account varchar(64) not null unique,
    authority_address varchar(64) not null,
    current_nonce_hash varchar(128),
    locked_by_withdrawal_id uuid references wallet_withdrawals(id),
    locked_at timestamptz,
    updated_at timestamptz not null
);

alter table wallet_withdrawals
    add column if not exists actual_fee_paid numeric(38, 18),
    add column if not exists network_fee_estimate numeric(38, 18),
    add column if not exists failure_reason varchar(500),
    add column if not exists failed_at timestamptz;

alter table wallet_withdrawals
    drop constraint if exists ck_wallet_withdrawals_status,
    drop constraint if exists ck_wallet_withdrawals_lifecycle;

alter table wallet_withdrawals
    add constraint ck_wallet_withdrawals_status
        check (status in ('REQUESTED', 'APPROVED', 'REJECTED', 'BROADCASTED', 'CONFIRMED', 'FAILED')),
    add constraint ck_wallet_withdrawals_lifecycle check (
        (status = 'REQUESTED'
            and approved_at is null and rejected_at is null and broadcasted_at is null and confirmed_at is null and failed_at is null
            and settlement_ledger_transaction_id is null and release_ledger_transaction_id is null)
        or (status = 'APPROVED'
            and approved_at is not null and approved_by is not null
            and rejected_at is null and broadcasted_at is null and confirmed_at is null and failed_at is null
            and settlement_ledger_transaction_id is null and release_ledger_transaction_id is null)
        or (status = 'REJECTED'
            and rejected_at is not null and rejected_by is not null and rejection_reason is not null
            and release_ledger_transaction_id is not null
            and broadcasted_at is null and confirmed_at is null and failed_at is null and settlement_ledger_transaction_id is null)
        or (status = 'BROADCASTED'
            and approved_at is not null and approved_by is not null
            and broadcasted_at is not null and broadcast_tx_hash is not null
            and confirmed_at is null and failed_at is null and settlement_ledger_transaction_id is null and release_ledger_transaction_id is null)
        or (status = 'CONFIRMED'
            and approved_at is not null and approved_by is not null
            and broadcasted_at is not null and broadcast_tx_hash is not null
            and confirmed_at is not null and settlement_ledger_transaction_id is not null
            and failed_at is null and release_ledger_transaction_id is null)
        or (status = 'FAILED'
            and failed_at is not null and failure_reason is not null
            and release_ledger_transaction_id is not null
            and confirmed_at is null and settlement_ledger_transaction_id is null)
    );

alter table wallet_withdrawal_queue
    drop constraint if exists ck_wallet_withdrawal_queue_status,
    drop constraint if exists ck_wallet_withdrawal_queue_error;

alter table wallet_withdrawal_queue
    add constraint ck_wallet_withdrawal_queue_status check (
        status in (
            'REQUESTED', 'VALIDATING', 'APPROVED', 'WAITING_SIGN', 'BUILDING_TRANSACTION', 'BUILD_FAILED',
            'TRANSACTION_BUILT', 'WAITING_SIGNER', 'SIGNING', 'AWAITING_OFFLINE_SIGNATURE', 'SIGNED', 'SIGN_FAILED',
            'WAITING_BROADCAST', 'BROADCASTING', 'BROADCAST_FAILED', 'BROADCASTED', 'PENDING_CONFIRMATIONS',
            'CONFIRMING', 'CONFIRMATION_FAILED', 'REORG_DETECTED', 'REVERTED_ON_CHAIN', 'CHAIN_REVIEW_REQUIRED',
            'CONFIRMED', 'FAILED', 'CANCELLED'
        )
    ),
    add constraint ck_wallet_withdrawal_queue_error check (
        (status in ('FAILED', 'BUILD_FAILED', 'SIGN_FAILED', 'BROADCAST_FAILED', 'CONFIRMATION_FAILED', 'REORG_DETECTED', 'CHAIN_REVIEW_REQUIRED', 'REVERTED_ON_CHAIN') and last_error is not null)
        or (status not in ('FAILED', 'BUILD_FAILED', 'SIGN_FAILED', 'BROADCAST_FAILED', 'CONFIRMATION_FAILED', 'REORG_DETECTED', 'CHAIN_REVIEW_REQUIRED', 'REVERTED_ON_CHAIN') and last_error is null)
    );

alter table wallet_withdrawal_queue_transitions
    drop constraint if exists ck_wallet_withdrawal_queue_transitions_status;

alter table wallet_withdrawal_queue_transitions
    add constraint ck_wallet_withdrawal_queue_transitions_status check (
        status in (
            'REQUESTED', 'VALIDATING', 'APPROVED', 'WAITING_SIGN', 'BUILDING_TRANSACTION', 'BUILD_FAILED',
            'TRANSACTION_BUILT', 'WAITING_SIGNER', 'SIGNING', 'AWAITING_OFFLINE_SIGNATURE', 'SIGNED', 'SIGN_FAILED',
            'WAITING_BROADCAST', 'BROADCASTING', 'BROADCAST_FAILED', 'BROADCASTED', 'PENDING_CONFIRMATIONS',
            'CONFIRMING', 'CONFIRMATION_FAILED', 'REORG_DETECTED', 'REVERTED_ON_CHAIN', 'CHAIN_REVIEW_REQUIRED',
            'CONFIRMED', 'FAILED', 'CANCELLED'
        )
    );

alter table blockchain_canonical_blocks
    drop constraint if exists ck_blockchain_canonical_blocks_consensus;

alter table blockchain_canonical_blocks
    add constraint ck_blockchain_canonical_blocks_consensus check (
        provider_consensus in ('AGREED', 'INSUFFICIENT_PROVIDERS', 'PROVIDER_DISAGREEMENT', 'TRANSACTION_NOT_FOUND', 'REORG_SUSPECTED', 'ON_CHAIN_FAILED')
    );

alter table wallet_audit_events drop constraint if exists ck_wallet_audit_events_type;
alter table wallet_audit_events
    add constraint ck_wallet_audit_events_type check (
        event_type in (
            'ASSET_REGISTERED',
            'NETWORK_REGISTERED',
            'HD_WALLET_CONFIGURED',
            'DEPOSIT_ADDRESS_ASSIGNED',
            'DEPOSIT_DETECTED',
            'DEPOSIT_CONFIRMATIONS_UPDATED',
            'DEPOSIT_POSTED',
            'DEPOSIT_REORGED',
            'DEPOSIT_SWEPT',
            'DEPOSIT_SANCTIONS_BLOCKED',
            'GAS_TOPUP_SENT',
            'WITHDRAWAL_REQUESTED',
            'WITHDRAWAL_EMAIL_CONFIRMATION_ISSUED',
            'WITHDRAWAL_EMAIL_CONFIRMED',
            'WITHDRAWAL_MFA_CONFIRMED',
            'WITHDRAWAL_QUEUED',
            'WITHDRAWAL_QUEUE_TRANSITIONED',
            'WITHDRAWAL_APPROVED',
            'WITHDRAWAL_REJECTED',
            'WITHDRAWAL_FAILED_REFUNDED',
            'WITHDRAWAL_OFFLINE_SIGNATURE_REQUESTED',
            'WITHDRAWAL_BROADCAST_RECORDED',
            'WITHDRAWAL_BROADCAST_SUBMITTED',
            'WITHDRAWAL_BROADCAST_FAILED',
            'WITHDRAWAL_CONFIRMATIONS_UPDATED',
            'WITHDRAWAL_CONFIRMATION_FAILED',
            'WITHDRAWAL_REORG_DETECTED',
            'WITHDRAWAL_REVERTED_ON_CHAIN',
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
