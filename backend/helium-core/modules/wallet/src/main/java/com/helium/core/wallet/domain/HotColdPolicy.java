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
@Table(name = "wallet_hot_cold_policies")
public class HotColdPolicy {
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "asset_code", nullable = false, length = 32)
    private String assetCode;

    @Column(name = "network_code", nullable = false, length = 40)
    private String networkCode;

    @Column(name = "hot_address", nullable = false, length = 160)
    private String hotAddress;

    @Column(name = "cold_address", nullable = false, length = 160)
    private String coldAddress;

    @Column(name = "max_hot_balance", nullable = false, precision = 38, scale = 18)
    private BigDecimal maxHotBalance;

    @Column(name = "target_hot_balance", nullable = false, precision = 38, scale = 18)
    private BigDecimal targetHotBalance;

    @Column(name = "min_gas_reserve", nullable = false, precision = 38, scale = 18)
    private BigDecimal minGasReserve;

    @Column(name = "sweep_enabled", nullable = false)
    private boolean sweepEnabled;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected HotColdPolicy() {}

    public static HotColdPolicy create(
        String assetCode,
        String networkCode,
        String hotAddress,
        String coldAddress,
        BigDecimal maxHotBalance,
        BigDecimal targetHotBalance,
        BigDecimal minGasReserve,
        boolean sweepEnabled,
        Instant now
    ) {
        HotColdPolicy policy = new HotColdPolicy();
        policy.id = UUID.randomUUID();
        policy.assetCode = Asset.normalizeCode(assetCode);
        policy.networkCode = BlockchainNetwork.normalizeNetworkCode(networkCode);
        policy.update(hotAddress, coldAddress, maxHotBalance, targetHotBalance, minGasReserve, sweepEnabled, now);
        policy.createdAt = Objects.requireNonNull(now, "now");
        return policy;
    }

    public void update(
        String hotAddress,
        String coldAddress,
        BigDecimal maxHotBalance,
        BigDecimal targetHotBalance,
        BigDecimal minGasReserve,
        boolean sweepEnabled,
        Instant now
    ) {
        this.hotAddress = BlockchainNetwork.requireText(hotAddress, "hotAddress", 160);
        this.coldAddress = BlockchainNetwork.requireText(coldAddress, "coldAddress", 160);
        this.maxHotBalance = BlockchainNetwork.requireNonNegative(maxHotBalance, "maxHotBalance");
        this.targetHotBalance = BlockchainNetwork.requireNonNegative(targetHotBalance, "targetHotBalance");
        this.minGasReserve = minGasReserve == null ? BigDecimal.ZERO : BlockchainNetwork.requireNonNegative(minGasReserve, "minGasReserve");
        if (this.maxHotBalance.compareTo(this.targetHotBalance) < 0) {
            throw new WalletValidationException("maxHotBalance must be >= targetHotBalance");
        }
        this.sweepEnabled = sweepEnabled;
        this.updatedAt = Objects.requireNonNull(now, "now");
    }

    public UUID id() { return id; }
    public String assetCode() { return assetCode; }
    public String networkCode() { return networkCode; }
    public String hotAddress() { return hotAddress; }
    public String coldAddress() { return coldAddress; }
    public BigDecimal maxHotBalance() { return maxHotBalance; }
    public BigDecimal targetHotBalance() { return targetHotBalance; }
    public BigDecimal minGasReserve() { return minGasReserve; }
    public boolean sweepEnabled() { return sweepEnabled; }
}
