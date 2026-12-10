package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.WithdrawalQueueItem;
import com.helium.core.wallet.domain.WithdrawalQueueStatus;
import com.helium.core.wallet.infrastructure.WithdrawalQueueRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnProperty(name = "helium.wallet.custody.signing.worker.enabled", havingValue = "true")
public class CustodySigningWorker {
    private static final Logger log = LoggerFactory.getLogger(CustodySigningWorker.class);
    private static final UUID SENTINEL_ID = new UUID(0L, 0L);

    private final WithdrawalQueueRepository queueRepository;
    private final CustodySigningService signingService;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public CustodySigningWorker(
        WithdrawalQueueRepository queueRepository,
        CustodySigningService signingService,
        Clock clock
    ) {
        this(queueRepository, signingService, clock, null);
    }

    @Autowired
    public CustodySigningWorker(
        WithdrawalQueueRepository queueRepository,
        CustodySigningService signingService,
        Clock clock,
        PlatformTransactionManager transactionManager
    ) {
        this.queueRepository = queueRepository;
        this.signingService = signingService;
        this.clock = clock;
        this.transactionTemplate = transactionManager != null ? new TransactionTemplate(transactionManager) : null;
    }

    @Scheduled(fixedDelayString = "${helium.wallet.custody.signing.worker.poll-interval-ms:5000}")
    public void signReadyWithdrawals() {
        if (transactionTemplate == null) {
            processFallback();
            return;
        }
        List<UUID> seen = new ArrayList<>();
        seen.add(SENTINEL_ID);
        for (int i = 0; i < 50; i++) {
            UUID claimed = transactionTemplate.execute(status -> {
                Instant now = clock.instant();
                Optional<UUID> next = queueRepository.claimNextForSigning(now, now.minusSeconds(10), seen);
                if (next.isEmpty()) {
                    return null;
                }
                UUID id = next.get();
                try {
                    signingService.sign(id);
                } catch (RuntimeException exception) {
                    log.warn("Custody signing failed for withdrawal {}", id, exception);
                }
                return id;
            });
            if (claimed == null) {
                break;
            }
            seen.add(claimed);
        }
    }

    private void processFallback() {
        for (WithdrawalQueueItem item : queueRepository.findTop50ByStatusInOrderByUpdatedAtAsc(List.of(
            WithdrawalQueueStatus.WAITING_SIGNER,
            WithdrawalQueueStatus.SIGN_FAILED
        ))) {
            if (item.status() == WithdrawalQueueStatus.SIGN_FAILED
                && item.nextSignAttemptAt() != null
                && item.nextSignAttemptAt().isAfter(clock.instant())) {
                continue;
            }
            try {
                signingService.sign(item.withdrawalId());
            } catch (RuntimeException exception) {
                log.warn("Custody signing failed for withdrawal {}", item.withdrawalId(), exception);
            }
        }
    }
}
