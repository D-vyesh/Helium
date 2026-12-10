package com.helium.core.wallet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "wallet_btc_utxo_locks")
public class BtcUtxoLock {
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "network_code", nullable = false, updatable = false, length = 40)
    private String networkCode;

    @Column(name = "txid", nullable = false, updatable = false, length = 128)
    private String txid;

    @Column(name = "vout", nullable = false, updatable = false)
    private int vout;

    @Column(name = "amount_satoshi", nullable = false, updatable = false)
    private long amountSatoshi;

    @Column(name = "locked_by_withdrawal_id", updatable = false)
    private UUID lockedByWithdrawalId;

    @Column(name = "sweep_batch_id", updatable = false)
    private UUID sweepBatchId;

    @Column(name = "locked_at", nullable = false, updatable = false)
    private Instant lockedAt;

    @Column(name = "released_at")
    private Instant releasedAt;

    protected BtcUtxoLock() {}

    public static BtcUtxoLock lockForWithdrawal(
        String networkCode,
        String txid,
        int vout,
        long amountSatoshi,
        UUID withdrawalId,
        Instant now
    ) {
        BtcUtxoLock lock = new BtcUtxoLock();
        lock.id = UUID.randomUUID();
        lock.networkCode = BlockchainNetwork.normalizeNetworkCode(networkCode);
        lock.txid = BlockchainNetwork.requireText(txid, "txid", 128);
        lock.vout = vout;
        lock.amountSatoshi = Math.max(1L, amountSatoshi);
        lock.lockedByWithdrawalId = Objects.requireNonNull(withdrawalId, "withdrawalId");
        lock.lockedAt = Objects.requireNonNull(now, "now");
        return lock;
    }

    public void release(Instant now) {
        if (this.releasedAt == null) {
            this.releasedAt = Objects.requireNonNull(now, "now");
        }
    }

    public UUID id() { return id; }
    public String networkCode() { return networkCode; }
    public String txid() { return txid; }
    public int vout() { return vout; }
    public long amountSatoshi() { return amountSatoshi; }
    public UUID lockedByWithdrawalId() { return lockedByWithdrawalId; }
    public Instant releasedAt() { return releasedAt; }
}
