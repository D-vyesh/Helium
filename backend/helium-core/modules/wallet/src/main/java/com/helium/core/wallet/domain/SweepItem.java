package com.helium.core.wallet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "wallet_sweep_items")
public class SweepItem {
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "batch_id", nullable = false, updatable = false)
    private UUID batchId;

    @Column(name = "deposit_id", nullable = false, unique = true, updatable = false)
    private UUID depositId;

    @Column(name = "source_address", nullable = false, updatable = false, length = 160)
    private String sourceAddress;

    @Column(name = "amount", nullable = false, updatable = false, precision = 38, scale = 18)
    private BigDecimal amount;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    protected SweepItem() {}

    public static SweepItem create(UUID batchId, UUID depositId, String sourceAddress, BigDecimal amount) {
        SweepItem item = new SweepItem();
        item.id = UUID.randomUUID();
        item.batchId = Objects.requireNonNull(batchId, "batchId");
        item.depositId = Objects.requireNonNull(depositId, "depositId");
        item.sourceAddress = BlockchainNetwork.requireText(sourceAddress, "sourceAddress", 160);
        item.amount = BlockchainNetwork.requirePositive(amount, "amount");
        item.status = "PENDING";
        return item;
    }

    public void markSwept() { this.status = "SWEPT"; }
    public void markFailed() { this.status = "FAILED"; }

    public UUID id() { return id; }
    public UUID batchId() { return batchId; }
    public UUID depositId() { return depositId; }
    public String sourceAddress() { return sourceAddress; }
    public BigDecimal amount() { return amount; }
    public String status() { return status; }
}
