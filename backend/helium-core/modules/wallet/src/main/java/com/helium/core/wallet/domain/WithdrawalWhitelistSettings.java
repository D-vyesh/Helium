package com.helium.core.wallet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Whether a user's withdrawals are restricted to their allowlist. Switching enforcement on is
 * immediate; switching it off only takes effect after a delay, so a stolen session cannot lift the
 * restriction and withdraw straight away.
 */
@Entity
@Table(name = "wallet_withdrawal_whitelist_settings")
public class WithdrawalWhitelistSettings {
    @Id
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "enforced", nullable = false)
    private boolean enforced;

    @Column(name = "disable_effective_at")
    private Instant disableEffectiveAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected WithdrawalWhitelistSettings() {
    }

    private WithdrawalWhitelistSettings(UUID userId, Instant now) {
        this.userId = Objects.requireNonNull(userId, "userId");
        this.enforced = false;
        this.updatedAt = Objects.requireNonNull(now, "now");
    }

    public static WithdrawalWhitelistSettings defaults(UUID userId, Instant now) {
        return new WithdrawalWhitelistSettings(userId, now);
    }

    public void enable(Instant now) {
        settle(now);
        enforced = true;
        disableEffectiveAt = null;
        updatedAt = now;
    }

    /** Schedules enforcement to end after {@code delay}; a pending request keeps its original time. */
    public void requestDisable(Instant now, Duration delay) {
        settle(now);
        if (!enforced || disableEffectiveAt != null) {
            return;
        }
        disableEffectiveAt = now.plus(delay);
        updatedAt = now;
    }

    /** True when withdrawals must currently go to an allowlisted address. */
    public boolean enforcedAt(Instant now) {
        return enforced && (disableEffectiveAt == null || now.isBefore(disableEffectiveAt));
    }

    /** Applies a disable request whose time has come. */
    public void settle(Instant now) {
        if (enforced && disableEffectiveAt != null && !now.isBefore(disableEffectiveAt)) {
            enforced = false;
            disableEffectiveAt = null;
            updatedAt = now;
        }
    }

    public UUID userId() { return userId; }
    public Instant disableEffectiveAt() { return disableEffectiveAt; }
}
