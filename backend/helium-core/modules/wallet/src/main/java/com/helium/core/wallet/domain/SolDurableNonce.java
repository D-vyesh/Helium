package com.helium.core.wallet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "wallet_sol_durable_nonces")
public class SolDurableNonce {
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "network_code", nullable = false, updatable = false, length = 40)
    private String networkCode;

    @Column(name = "nonce_account", nullable = false, unique = true, length = 64)
    private String nonceAccount;

    @Column(name = "authority_address", nullable = false, length = 64)
    private String authorityAddress;

    @Column(name = "current_nonce_hash", length = 128)
    private String currentNonceHash;

    @Column(name = "locked_by_withdrawal_id")
    private UUID lockedByWithdrawalId;

    @Column(name = "locked_at")
    private Instant lockedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SolDurableNonce() {}

    public static SolDurableNonce register(
        String networkCode,
        String nonceAccount,
        String authorityAddress,
        String currentNonceHash,
        Instant now
    ) {
        SolDurableNonce entity = new SolDurableNonce();
        entity.id = UUID.randomUUID();
        entity.networkCode = BlockchainNetwork.normalizeNetworkCode(networkCode);
        entity.nonceAccount = BlockchainNetwork.requireText(nonceAccount, "nonceAccount", 64);
        entity.authorityAddress = BlockchainNetwork.requireText(authorityAddress, "authorityAddress", 64);
        entity.currentNonceHash = currentNonceHash;
        entity.updatedAt = Objects.requireNonNull(now, "now");
        return entity;
    }

    public void claim(UUID withdrawalId, String latestNonceHash, Instant now) {
        if (this.lockedByWithdrawalId != null && !this.lockedByWithdrawalId.equals(withdrawalId)) {
            throw new WalletValidationException("durable nonce account is already locked");
        }
        this.lockedByWithdrawalId = Objects.requireNonNull(withdrawalId, "withdrawalId");
        if (latestNonceHash != null && !latestNonceHash.isBlank()) {
            this.currentNonceHash = latestNonceHash.trim();
        }
        this.lockedAt = Objects.requireNonNull(now, "now");
        this.updatedAt = this.lockedAt;
    }

    public void release(String nextNonceHash, Instant now) {
        this.lockedByWithdrawalId = null;
        this.lockedAt = null;
        if (nextNonceHash != null && !nextNonceHash.isBlank()) {
            this.currentNonceHash = nextNonceHash.trim();
        }
        this.updatedAt = Objects.requireNonNull(now, "now");
    }

    public UUID id() { return id; }
    public String networkCode() { return networkCode; }
    public String nonceAccount() { return nonceAccount; }
    public String authorityAddress() { return authorityAddress; }
    public String currentNonceHash() { return currentNonceHash; }
    public UUID lockedByWithdrawalId() { return lockedByWithdrawalId; }
}
