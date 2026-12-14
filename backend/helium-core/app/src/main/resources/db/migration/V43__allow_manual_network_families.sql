-- V43: Allow manually operated networks again.
--
-- V40 limited wallet_blockchain_networks.network_family to BTC/ETH/SOL. The wallet still
-- supports other networks (for example USDT on TRON) through the manual operations workflow:
-- BlockchainNetwork infers their family from the asset code, and withdrawals on them are
-- broadcast by operations rather than by the automated broadcaster. With the V40 check,
-- registering such a network failed with a constraint violation.
--
-- BTC, ETH and SOL keep their automated custody paths; any other family is treated as manual.

alter table wallet_blockchain_networks
    drop constraint if exists ck_wallet_blockchain_networks_family;

alter table wallet_blockchain_networks
    add constraint ck_wallet_blockchain_networks_family
        check (network_family ~ '^[A-Z0-9]{2,20}$');
