package com.helium.core.wallet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "wallet_gas_topups")
public class GasTopup {
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "network_code", nullable = false, updatable = false, length = 40)
    private String networkCode;

    @Column(name = "source_address", nullable = false, updatable = false, length = 160)
    private String sourceAddress;

    @Column(name = "destination_address", nullable = false, updatable = false, length = 160)
    private String destinationAddress;

    @Column(name = "asset_code", nullable = false, updatable = false, length = 32)
    private String assetCode;

    @Column(name = "amount", nullable = false, updatable = false, precision = 38, scale = 18)
    private BigDecimal amount;

    @Column(name = "tx_hash", length = 160)
    private String txHash;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "error_reason", length = 500)
    private String errorReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    protected GasTopup() {}

    public static GasTopup pending(
        String networkCode,
        String sourceAddress,
        String destinationAddress,
        String assetCode,
        BigDecimal amount,
        Instant now
    ) {
        GasTopup topup = new GasTopup();
        topup.id = UUID.randomUUID();
        topup.networkCode = BlockchainNetwork.normalizeNetworkCode(networkCode);
        topup.sourceAddress = BlockchainNetwork.requireText(sourceAddress, "sourceAddress", 160);
        topup.destinationAddress = BlockchainNetwork.requireText(destinationAddress, "destinationAddress", 160);
        topup.assetCode = Asset.normalizeCode(assetCode);
        topup.amount = BlockchainNetwork.requirePositive(amount, "amount");
        topup.status = "PENDING";
        topup.createdAt = Objects.requireNonNull(now, "now");
        return topup;
    }

    public void markBroadcasted(String txHash) {
        this.txHash = BlockchainNetwork.requireText(txHash, "txHash", 160);
        this.status = "BROADCASTED";
    }

    public void markConfirmed(Instant now) {
        this.status = "CONFIRMED";
        this.confirmedAt = Objects.requireNonNull(now, "now");
    }

    public void markFailed(String reason) {
        this.status = "FAILED";
        this.errorReason = BlockchainNetwork.requireText(reason, "errorReason", 500);
    }

    public UUID id() { return id; }
    public String networkCode() { return networkCode; }
    public String destinationAddress() { return destinationAddress; }
    public String txHash() { return txHash; }
    public String status() { return status; }
}
