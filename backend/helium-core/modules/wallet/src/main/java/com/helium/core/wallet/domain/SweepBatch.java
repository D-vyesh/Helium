package com.helium.core.wallet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "wallet_sweep_batches")
public class SweepBatch {
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "asset_code", nullable = false, updatable = false, length = 32)
    private String assetCode;

    @Column(name = "network_code", nullable = false, updatable = false, length = 40)
    private String networkCode;

    @Column(name = "destination_address", nullable = false, updatable = false, length = 160)
    private String destinationAddress;

    @Column(name = "tx_hash", length = 160)
    private String txHash;

    @Column(name = "total_amount", nullable = false, precision = 38, scale = 18)
    private BigDecimal totalAmount;

    @Column(name = "gas_fee_paid", precision = 38, scale = 18)
    private BigDecimal gasFeePaid;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "error_reason", length = 500)
    private String errorReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "broadcasted_at")
    private Instant broadcastedAt;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected SweepBatch() {}

    public static SweepBatch start(
        String assetCode,
        String networkCode,
        String destinationAddress,
        BigDecimal totalAmount,
        Instant now
    ) {
        SweepBatch batch = new SweepBatch();
        batch.id = UUID.randomUUID();
        batch.assetCode = Asset.normalizeCode(assetCode);
        batch.networkCode = BlockchainNetwork.normalizeNetworkCode(networkCode);
        batch.destinationAddress = BlockchainNetwork.requireText(destinationAddress, "destinationAddress", 160);
        batch.totalAmount = BlockchainNetwork.requirePositive(totalAmount, "totalAmount");
        batch.status = "PENDING";
        batch.createdAt = Objects.requireNonNull(now, "now");
        return batch;
    }

    public void markBroadcasted(String txHash, BigDecimal gasFeePaid, Instant now) {
        this.txHash = BlockchainNetwork.requireText(txHash, "txHash", 160);
        this.gasFeePaid = gasFeePaid == null ? null : BlockchainNetwork.requireNonNegative(gasFeePaid, "gasFeePaid");
        this.status = "BROADCASTED";
        this.broadcastedAt = Objects.requireNonNull(now, "now");
        this.errorReason = null;
    }

    public void markConfirmed(BigDecimal actualFeePaid, Instant now) {
        if (actualFeePaid != null) {
            this.gasFeePaid = BlockchainNetwork.requireNonNegative(actualFeePaid, "gasFeePaid");
        }
        this.status = "CONFIRMED";
        this.confirmedAt = Objects.requireNonNull(now, "now");
    }

    public void markFailed(String reason) {
        this.status = "FAILED";
        this.errorReason = BlockchainNetwork.requireText(reason, "errorReason", 500);
    }

    public UUID id() { return id; }
    public String assetCode() { return assetCode; }
    public String networkCode() { return networkCode; }
    public String destinationAddress() { return destinationAddress; }
    public String txHash() { return txHash; }
    public BigDecimal totalAmount() { return totalAmount; }
    public BigDecimal gasFeePaid() { return gasFeePaid; }
    public String status() { return status; }
}
