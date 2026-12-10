package com.helium.core.wallet.application;

import com.helium.core.ledger.application.LedgerAccountView;
import com.helium.core.ledger.application.LedgerPostingCommand;
import com.helium.core.ledger.application.LedgerPostingPort;
import com.helium.core.ledger.application.LedgerPostingResult;
import com.helium.core.ledger.application.PostingLineCommand;
import com.helium.core.ledger.domain.AuditMetadata;
import com.helium.core.ledger.domain.LedgerTransactionType;
import com.helium.core.ledger.domain.PostingDirection;
import com.helium.core.wallet.domain.BtcUtxoLock;
import com.helium.core.wallet.domain.EthNonceLease;
import com.helium.core.wallet.domain.SolDurableNonce;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.domain.Withdrawal;
import com.helium.core.wallet.domain.WithdrawalQueueItem;
import com.helium.core.wallet.domain.WithdrawalQueueStatus;
import com.helium.core.wallet.domain.WithdrawalStatus;
import com.helium.core.wallet.infrastructure.BtcUtxoLockRepository;
import com.helium.core.wallet.infrastructure.EthNonceLeaseRepository;
import com.helium.core.wallet.infrastructure.SolDurableNonceRepository;
import com.helium.core.wallet.infrastructure.UnsignedTransactionRepository;
import com.helium.core.wallet.infrastructure.SignedTransactionRepository;
import com.helium.core.wallet.infrastructure.WithdrawalQueueRepository;
import com.helium.core.wallet.infrastructure.WithdrawalRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Releases reserved user funds (USER:LOCKED -> USER:AVAILABLE) and cleans up chain locks
 * when a withdrawal permanently fails or reverts on-chain.
 */
@Service
public class WithdrawalFailureRecoveryService {
    private final WithdrawalRepository withdrawalRepository;
    private final WithdrawalQueueRepository queueRepository;
    private final UnsignedTransactionRepository unsignedTransactionRepository;
    private final SignedTransactionRepository signedTransactionRepository;
    private final BtcUtxoLockRepository btcUtxoLockRepository;
    private final EthNonceLeaseRepository ethNonceLeaseRepository;
    private final SolDurableNonceRepository solDurableNonceRepository;
    private final WalletLedgerAccounts ledgerAccounts;
    private final LedgerPostingPort ledgerPostingPort;
    private final WalletAuditService auditService;
    private final Clock clock;

    public WithdrawalFailureRecoveryService(
        WithdrawalRepository withdrawalRepository,
        WithdrawalQueueRepository queueRepository,
        UnsignedTransactionRepository unsignedTransactionRepository,
        SignedTransactionRepository signedTransactionRepository,
        BtcUtxoLockRepository btcUtxoLockRepository,
        EthNonceLeaseRepository ethNonceLeaseRepository,
        SolDurableNonceRepository solDurableNonceRepository,
        WalletLedgerAccounts ledgerAccounts,
        LedgerPostingPort ledgerPostingPort,
        WalletAuditService auditService,
        Clock clock
    ) {
        this.withdrawalRepository = withdrawalRepository;
        this.queueRepository = queueRepository;
        this.unsignedTransactionRepository = unsignedTransactionRepository;
        this.signedTransactionRepository = signedTransactionRepository;
        this.btcUtxoLockRepository = btcUtxoLockRepository;
        this.ethNonceLeaseRepository = ethNonceLeaseRepository;
        this.solDurableNonceRepository = solDurableNonceRepository;
        this.ledgerAccounts = ledgerAccounts;
        this.ledgerPostingPort = ledgerPostingPort;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failAndRefundInNewTransaction(UUID withdrawalId, String actorId, String reason) {
        failAndRefund(withdrawalId, actorId, reason);
    }

    @Transactional
    public void failAndRefund(UUID withdrawalId, String actorId, String reason) {
        Withdrawal withdrawal = withdrawalRepository.findByIdForUpdate(withdrawalId).orElse(null);
        if (withdrawal == null || withdrawal.status() == WithdrawalStatus.CONFIRMED
            || withdrawal.status() == WithdrawalStatus.REJECTED
            || withdrawal.status() == WithdrawalStatus.FAILED) {
            return;
        }
        Instant now = clock.instant();
        LedgerAccountView locked = ledgerAccounts.userLocked(withdrawal.userId().toString(), withdrawal.assetCode());
        LedgerAccountView available = ledgerAccounts.userAvailable(withdrawal.userId().toString(), withdrawal.assetCode());
        String businessReference = "wallet:withdrawal-release:" + withdrawal.id();
        LedgerPostingResult release = ledgerPostingPort.post(new LedgerPostingCommand(
            LedgerTransactionType.WITHDRAWAL,
            businessReference,
            businessReference,
            "refund failed wallet withdrawal funds",
            AuditMetadata.of(actorId, "wallet", businessReference, withdrawal.clientRequestId(), reason),
            List.of(
                new PostingLineCommand(locked.accountId(), PostingDirection.DEBIT, withdrawal.totalDebit()),
                new PostingLineCommand(available.accountId(), PostingDirection.CREDIT, withdrawal.totalDebit())
            )
        ));
        withdrawal.failAndRelease(actorId, reason, release.transactionId(), now);
        withdrawalRepository.save(withdrawal);

        queueRepository.findByWithdrawalIdForUpdate(withdrawalId).ifPresent(item -> {
            if (item.status() != WithdrawalQueueStatus.FAILED && item.status() != WithdrawalQueueStatus.CONFIRMED
                && item.status() != WithdrawalQueueStatus.CANCELLED) {
                item.transitionTo(WithdrawalQueueStatus.FAILED, reason, now);
            }
        });
        releaseOperationalLocks(withdrawalId, now);
        auditService.record(WalletAuditEventType.WITHDRAWAL_FAILED_REFUNDED, withdrawalId, actorId, reason);
    }

    @Transactional
    public void releaseOperationalLocks(UUID withdrawalId, Instant now) {
        for (BtcUtxoLock lock : btcUtxoLockRepository.findAllByLockedByWithdrawalIdAndReleasedAtIsNull(withdrawalId)) {
            lock.release(now);
            btcUtxoLockRepository.save(lock);
        }
        for (EthNonceLease lease : ethNonceLeaseRepository.findAllByWithdrawalId(withdrawalId)) {
            // Only release leases that have not already hit the network/confirmed
            if ("LEASED".equals(lease.status())) {
                lease.markReleased(now);
                ethNonceLeaseRepository.save(lease);
            }
        }
        for (SolDurableNonce nonce : solDurableNonceRepository.findAllByLockedByWithdrawalId(withdrawalId)) {
            nonce.release(null, now);
            solDurableNonceRepository.save(nonce);
        }
        unsignedTransactionRepository.findByWithdrawalIdAndActiveTrue(withdrawalId).ifPresent(tx -> {
            tx.deactivate();
            unsignedTransactionRepository.save(tx);
        });
        signedTransactionRepository.findByWithdrawalIdAndActiveTrue(withdrawalId).ifPresent(tx -> {
            tx.deactivate();
            signedTransactionRepository.save(tx);
        });
    }
}
