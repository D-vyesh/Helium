package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.SignedTransaction;
import com.helium.core.wallet.domain.UnsignedTransaction;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.domain.Withdrawal;
import com.helium.core.wallet.domain.WithdrawalQueueItem;
import com.helium.core.wallet.domain.WithdrawalQueueStatus;
import com.helium.core.wallet.infrastructure.SignedTransactionRepository;
import com.helium.core.wallet.infrastructure.UnsignedTransactionRepository;
import com.helium.core.wallet.infrastructure.WithdrawalQueueRepository;
import com.helium.core.wallet.infrastructure.WithdrawalRepository;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persists failure transitions and refunds in isolated REQUIRES_NEW transactions so
 * UnexpectedRollbackException in an outer attempt transaction never swallows failure state.
 */
@Service
public class WithdrawalQueueFailureRecorder {
    private final WithdrawalRepository withdrawalRepository;
    private final WithdrawalQueueRepository queueRepository;
    private final WithdrawalQueueService queueService;
    private final WithdrawalFailureRecoveryService failureRecoveryService;
    private final UnsignedTransactionRepository unsignedTransactionRepository;
    private final SignedTransactionRepository signedTransactionRepository;
    private final WalletAuditService auditService;
    private final Clock clock;

    public WithdrawalQueueFailureRecorder(
        WithdrawalRepository withdrawalRepository,
        WithdrawalQueueRepository queueRepository,
        WithdrawalQueueService queueService,
        WithdrawalFailureRecoveryService failureRecoveryService,
        UnsignedTransactionRepository unsignedTransactionRepository,
        SignedTransactionRepository signedTransactionRepository,
        WalletAuditService auditService,
        Clock clock
    ) {
        this.withdrawalRepository = withdrawalRepository;
        this.queueRepository = queueRepository;
        this.queueService = queueService;
        this.failureRecoveryService = failureRecoveryService;
        this.unsignedTransactionRepository = unsignedTransactionRepository;
        this.signedTransactionRepository = signedTransactionRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordBuildFailure(UUID withdrawalId, String actorId, String reason, int maxRetries) {
        Withdrawal withdrawal = withdrawalRepository.findByIdForUpdate(withdrawalId).orElse(null);
        WithdrawalQueueItem item = queueRepository.findByWithdrawalIdForUpdate(withdrawalId).orElse(null);
        if (withdrawal == null || item == null) {
            return;
        }
        if (item.status() != WithdrawalQueueStatus.BUILDING_TRANSACTION) {
            item.transitionTo(WithdrawalQueueStatus.BUILDING_TRANSACTION, "retry failure recording", clock.instant());
        }
        int nextAttempts = item.buildAttempts() + 1;
        queueService.markBuildFailed(withdrawal, actorId, reason);
        if (nextAttempts >= maxRetries) {
            failureRecoveryService.failAndRefund(withdrawalId, actorId, "build failed after " + nextAttempts + " attempts: " + reason);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordOfflineSignatureRequested(UUID withdrawalId, String actorId, String reason) {
        Withdrawal withdrawal = withdrawalRepository.findByIdForUpdate(withdrawalId).orElse(null);
        if (withdrawal == null) {
            return;
        }
        queueService.markAwaitingOfflineSignature(withdrawal, actorId, reason);
        auditService.record(WalletAuditEventType.WITHDRAWAL_OFFLINE_SIGNATURE_REQUESTED, withdrawalId, actorId, reason);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSignFailure(UUID withdrawalId, String actorId, String reason, int maxRetries) {
        Withdrawal withdrawal = withdrawalRepository.findByIdForUpdate(withdrawalId).orElse(null);
        WithdrawalQueueItem item = queueRepository.findByWithdrawalIdForUpdate(withdrawalId).orElse(null);
        if (withdrawal == null || item == null) {
            return;
        }
        if (item.status() != WithdrawalQueueStatus.SIGNING) {
            item.transitionTo(WithdrawalQueueStatus.SIGNING, "sign failure recovery", clock.instant());
        }
        int nextAttempts = item.signAttempts() + 1;
        queueService.markSignFailed(withdrawal, actorId, reason);
        auditService.record(WalletAuditEventType.CUSTODY_SIGNING_FAILED, withdrawalId, actorId, reason);
        if (nextAttempts >= maxRetries) {
            failureRecoveryService.failAndRefund(withdrawalId, actorId, "custody signing failed after " + nextAttempts + " attempts: " + reason);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordBroadcastFailure(UUID withdrawalId, String actorId, String reason, boolean nonRetryable, int maxRetries) {
        Withdrawal withdrawal = withdrawalRepository.findByIdForUpdate(withdrawalId).orElse(null);
        WithdrawalQueueItem item = queueRepository.findByWithdrawalIdForUpdate(withdrawalId).orElse(null);
        if (withdrawal == null || item == null) {
            return;
        }
        if (item.status() != WithdrawalQueueStatus.BROADCASTING) {
            item.transitionTo(WithdrawalQueueStatus.BROADCASTING, "broadcast failure recovery", clock.instant());
        }
        int nextAttempts = item.broadcastAttempts() + 1;
        queueService.markBroadcastFailed(withdrawal, actorId, reason);
        auditService.record(WalletAuditEventType.WITHDRAWAL_BROADCAST_FAILED, withdrawalId, actorId, reason);
        if (nonRetryable || nextAttempts >= maxRetries) {
            failureRecoveryService.failAndRefund(withdrawalId, actorId, "broadcast failed: " + reason);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void requestRebuildForExpiredBlockhash(UUID withdrawalId, String actorId, String reason, int maxRebuilds) {
        Withdrawal withdrawal = withdrawalRepository.findByIdForUpdate(withdrawalId).orElse(null);
        if (withdrawal == null) {
            return;
        }
        unsignedTransactionRepository.findByWithdrawalIdAndActiveTrue(withdrawalId).ifPresent(u -> {
            u.deactivate();
            unsignedTransactionRepository.save(u);
        });
        signedTransactionRepository.findByWithdrawalIdAndActiveTrue(withdrawalId).ifPresent(s -> {
            s.deactivate();
            signedTransactionRepository.save(s);
        });
        int currentVersion = unsignedTransactionRepository.maxAttemptVersion(withdrawalId);
        if (currentVersion >= maxRebuilds) {
            failureRecoveryService.failAndRefund(withdrawalId, actorId, "exceeded max transaction rebuilds: " + reason);
            return;
        }
        queueService.requestRebuild(withdrawal, actorId, reason);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordConfirmationFailure(UUID withdrawalId, String actorId, String reason) {
        Withdrawal withdrawal = withdrawalRepository.findByIdForUpdate(withdrawalId).orElse(null);
        WithdrawalQueueItem item = queueRepository.findByWithdrawalIdForUpdate(withdrawalId).orElse(null);
        if (withdrawal == null || item == null) {
            return;
        }
        if (item.status() != WithdrawalQueueStatus.CONFIRMING) {
            item.transitionTo(WithdrawalQueueStatus.CONFIRMING, "confirmation retry recovery", clock.instant());
        }
        queueService.markConfirmationFailed(withdrawal, actorId, reason);
        auditService.record(WalletAuditEventType.WITHDRAWAL_CONFIRMATION_FAILED, withdrawalId, actorId, reason);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordOnChainReverted(UUID withdrawalId, String actorId, String reason) {
        Withdrawal withdrawal = withdrawalRepository.findByIdForUpdate(withdrawalId).orElse(null);
        if (withdrawal == null) {
            return;
        }
        queueService.markRevertedOnChain(withdrawal, actorId, reason);
        auditService.record(WalletAuditEventType.WITHDRAWAL_REVERTED_ON_CHAIN, withdrawalId, actorId, reason);
        failureRecoveryService.failAndRefund(withdrawalId, actorId, "on-chain transaction reverted: " + reason);
    }
}
