package com.helium.core.wallet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "wallet_deposit_address_pool")
public class DepositAddressPoolEntry {
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "network_code", nullable = false, updatable = false, length = 40)
    private String networkCode;

    @Column(name = "address", nullable = false, updatable = false, length = 160)
    private String address;

    @Column(name = "key_alias", nullable = false, updatable = false, length = 160)
    private String keyAlias;

    @Column(name = "key_version", nullable = false, updatable = false, length = 80)
    private String keyVersion;

    @Column(name = "custody_provider", nullable = false, updatable = false, length = 80)
    private String custodyProvider;

    @Column(name = "derivation_index", updatable = false)
    private Integer derivationIndex;

    @Column(name = "allocated_user_id")
    private UUID allocatedUserId;

    @Column(name = "allocated_at")
    private Instant allocatedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DepositAddressPoolEntry() {}

    public static DepositAddressPoolEntry create(
        String networkCode,
        String address,
        String keyAlias,
        String keyVersion,
        String custodyProvider,
        Integer derivationIndex,
        Instant now
    ) {
        DepositAddressPoolEntry entry = new DepositAddressPoolEntry();
        entry.id = UUID.randomUUID();
        entry.networkCode = BlockchainNetwork.normalizeNetworkCode(networkCode);
        entry.address = BlockchainNetwork.requireText(address, "address", 160);
        entry.keyAlias = BlockchainNetwork.requireText(keyAlias, "keyAlias", 160);
        entry.keyVersion = keyVersion == null || keyVersion.isBlank() ? "v1" : BlockchainNetwork.requireText(keyVersion, "keyVersion", 80);
        entry.custodyProvider = BlockchainNetwork.requireText(custodyProvider, "custodyProvider", 80);
        entry.derivationIndex = derivationIndex;
        entry.createdAt = Objects.requireNonNull(now, "now");
        return entry;
    }

    public void allocateTo(UUID userId, Instant now) {
        if (this.allocatedUserId != null) {
            throw new WalletValidationException("pool deposit address is already allocated");
        }
        this.allocatedUserId = Objects.requireNonNull(userId, "userId");
        this.allocatedAt = Objects.requireNonNull(now, "now");
    }

    public UUID id() { return id; }
    public String networkCode() { return networkCode; }
    public String address() { return address; }
    public String keyAlias() { return keyAlias; }
    public String keyVersion() { return keyVersion; }
    public String custodyProvider() { return custodyProvider; }
    public Integer derivationIndex() { return derivationIndex; }
    public UUID allocatedUserId() { return allocatedUserId; }
    public Instant allocatedAt() { return allocatedAt; }
}
