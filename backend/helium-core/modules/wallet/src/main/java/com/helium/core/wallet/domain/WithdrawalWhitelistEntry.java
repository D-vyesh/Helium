package com.helium.core.wallet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** One destination a user allows withdrawals to. Usable from {@link #activeFrom()} until removed. */
@Entity
@Table(name = "wallet_withdrawal_whitelist_entries")
public class WithdrawalWhitelistEntry {
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "asset_code", nullable = false, updatable = false, length = 32)
    private String assetCode;

    @Column(name = "network_code", nullable = false, updatable = false, length = 40)
    private String networkCode;

    @Column(name = "address", nullable = false, updatable = false, length = 160)
    private String address;

    @Column(name = "memo", updatable = false, length = 120)
    private String memo;

    @Column(name = "label", length = 80)
    private String label;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "active_from", nullable = false, updatable = false)
    private Instant activeFrom;

    @Column(name = "removed_at")
    private Instant removedAt;

    protected WithdrawalWhitelistEntry() {
    }

    private WithdrawalWhitelistEntry(
        UUID userId,
        String assetCode,
        String networkCode,
        String address,
        String memo,
        String label,
        Instant now,
        Duration activationDelay
    ) {
        this.id = UUID.randomUUID();
        this.userId = Objects.requireNonNull(userId, "userId");
        this.assetCode = Objects.requireNonNull(assetCode, "assetCode");
        this.networkCode = Objects.requireNonNull(networkCode, "networkCode");
        this.address = Objects.requireNonNull(address, "address");
        this.memo = normalizeMemo(memo);
        this.label = normalizeLabel(label);
        this.createdAt = Objects.requireNonNull(now, "now");
        if (activationDelay == null || activationDelay.isNegative()) {
            throw new WalletValidationException("activation delay must not be negative");
        }
        this.activeFrom = now.plus(activationDelay);
    }

    public static WithdrawalWhitelistEntry add(
        UUID userId,
        String assetCode,
        String networkCode,
        String address,
        String memo,
        String label,
        Instant now,
        Duration activationDelay
    ) {
        return new WithdrawalWhitelistEntry(userId, assetCode, networkCode, address, memo, label, now, activationDelay);
    }

    public void remove(Instant now) {
        if (removedAt == null) {
            removedAt = Objects.requireNonNull(now, "now");
        }
    }

    /** True when withdrawals may be sent to this entry at {@code now}. */
    public boolean usableAt(Instant now) {
        return removedAt == null && !activeFrom.isAfter(now);
    }

    /** True when this entry names {@code networkCode}/{@code address}/{@code memo} exactly. */
    public boolean matches(String networkCode, String address, String memo) {
        return this.networkCode.equals(networkCode)
            && this.address.equals(address)
            && Objects.equals(this.memo, normalizeMemo(memo));
    }

    public static String normalizeMemo(String memo) {
        if (memo == null || memo.isBlank()) {
            return null;
        }
        String trimmed = memo.trim();
        if (trimmed.length() > 120) {
            throw new WalletValidationException("memo must be at most 120 characters");
        }
        return trimmed;
    }

    private static String normalizeLabel(String label) {
        if (label == null || label.isBlank()) {
            return null;
        }
        String trimmed = label.trim();
        if (trimmed.length() > 80) {
            throw new WalletValidationException("label must be at most 80 characters");
        }
        return trimmed;
    }

    public UUID id() { return id; }
    public UUID userId() { return userId; }
    public String assetCode() { return assetCode; }
    public String networkCode() { return networkCode; }
    public String address() { return address; }
    public String memo() { return memo; }
    public String label() { return label; }
    public Instant createdAt() { return createdAt; }
    public Instant activeFrom() { return activeFrom; }
    public Instant removedAt() { return removedAt; }
}
