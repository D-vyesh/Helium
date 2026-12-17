package com.helium.core.wallet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "wallet_eth_nonce_leases")
public class EthNonceLease {
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "source_address", nullable = false, updatable = false, length = 160)
    private String sourceAddress;

    @Column(name = "chain_id", nullable = false, updatable = false)
    private long chainId;

    @Column(name = "nonce", nullable = false, updatable = false)
    private long nonce;

    @Column(name = "withdrawal_id", updatable = false)
    private UUID withdrawalId;

    @Column(name = "sweep_batch_id", updatable = false)
    private UUID sweepBatchId;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "tx_hash", length = 160)
    private String txHash;

    @Column(name = "leased_at", nullable = false, updatable = false)
    private Instant leasedAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "released_at")
    private Instant releasedAt;

    protected EthNonceLease() {}

    public static EthNonceLease leaseForWithdrawal(
        String sourceAddress,
        long chainId,
        long nonce,
        UUID withdrawalId,
        Instant now,
        Instant expiresAt
    ) {
        EthNonceLease lease = new EthNonceLease();
        lease.id = UUID.randomUUID();
        lease.sourceAddress = BlockchainNetwork.requireText(sourceAddress, "sourceAddress", 160).toLowerCase();
        lease.chainId = chainId;
        lease.nonce = nonce;
        lease.withdrawalId = Objects.requireNonNull(withdrawalId, "withdrawalId");
        lease.status = "LEASED";
        lease.leasedAt = Objects.requireNonNull(now, "now");
        lease.expiresAt = expiresAt;
        return lease;
    }

    public static EthNonceLease leaseForSweep(
        String sourceAddress,
        long chainId,
        long nonce,
        UUID sweepBatchId,
        Instant now,
        Instant expiresAt
    ) {
        EthNonceLease lease = new EthNonceLease();
        lease.id = UUID.randomUUID();
        lease.sourceAddress = BlockchainNetwork.requireText(sourceAddress, "sourceAddress", 160).toLowerCase();
        lease.chainId = chainId;
        lease.nonce = nonce;
        lease.sweepBatchId = Objects.requireNonNull(sweepBatchId, "sweepBatchId");
        lease.status = "LEASED";
        lease.leasedAt = Objects.requireNonNull(now, "now");
        lease.expiresAt = expiresAt;
        return lease;
    }

    public void markBroadcasted(String txHash) {
        this.status = "BROADCASTED";
        this.txHash = txHash;
    }

    public void markConfirmed(Instant now) {
        this.status = "CONFIRMED";
        this.releasedAt = Objects.requireNonNull(now, "now");
    }

    public void markReleased(Instant now) {
        this.status = "RELEASED";
        this.releasedAt = Objects.requireNonNull(now, "now");
    }

    public UUID id() { return id; }
    public String sourceAddress() { return sourceAddress; }
    public long chainId() { return chainId; }
    public long nonce() { return nonce; }
    public UUID withdrawalId() { return withdrawalId; }
    public UUID sweepBatchId() { return sweepBatchId; }
    public String txHash() { return txHash; }
    public String status() { return status; }
}
