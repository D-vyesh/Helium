package com.helium.core.wallet.application;

import com.helium.core.authuser.application.TrustedSystemActorAuthentication;
import com.helium.core.wallet.domain.WithdrawalQueueItem;
import com.helium.core.wallet.domain.WithdrawalQueueStatus;
import com.helium.core.wallet.infrastructure.WithdrawalQueueRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnProperty(name = "helium.wallet.confirmation.worker.enabled", havingValue = "true")
public class ConfirmationMonitorWorker {
    private static final Logger log = LoggerFactory.getLogger(ConfirmationMonitorWorker.class);
    private static final UUID SENTINEL_ID = new UUID(0L, 0L);

    private final WithdrawalQueueRepository queueRepository;
    private final ConfirmationMonitorService confirmationMonitorService;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public ConfirmationMonitorWorker(
        WithdrawalQueueRepository queueRepository,
        ConfirmationMonitorService confirmationMonitorService,
        Clock clock
    ) {
        this(queueRepository, confirmationMonitorService, clock, null);
    }

    @Autowired
    public ConfirmationMonitorWorker(
        WithdrawalQueueRepository queueRepository,
        ConfirmationMonitorService confirmationMonitorService,
        Clock clock,
        PlatformTransactionManager transactionManager
    ) {
        this.queueRepository = queueRepository;
        this.confirmationMonitorService = confirmationMonitorService;
        this.clock = clock;
        this.transactionTemplate = transactionManager != null ? new TransactionTemplate(transactionManager) : null;
    }

    @Scheduled(fixedDelayString = "${helium.wallet.confirmation.worker.poll-interval-ms:15000}")
    public void monitorConfirmations() {
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(TrustedSystemActorAuthentication.chainMonitor());
        try {
            if (transactionTemplate == null) {
                processFallback();
                return;
            }
            List<UUID> seen = new ArrayList<>();
            seen.add(SENTINEL_ID);
            for (int i = 0; i < 50; i++) {
                UUID claimed = transactionTemplate.execute(status -> {
                    Optional<UUID> next = queueRepository.claimNextForConfirmation(clock.instant(), seen);
                    if (next.isEmpty()) {
                        return null;
                    }
                    UUID id = next.get();
                    try {
                        confirmationMonitorService.check(id);
                    } catch (RuntimeException exception) {
                        log.warn("Confirmation monitor failed for withdrawal {}", id, exception);
                    }
                    return id;
                });
                if (claimed == null) {
                    break;
                }
                seen.add(claimed);
            }
        } finally {
            if (previous == null) {
                SecurityContextHolder.clearContext();
            } else {
                SecurityContextHolder.getContext().setAuthentication(previous);
            }
        }
    }

    private void processFallback() {
        for (WithdrawalQueueItem item : queueRepository.findTop50ByStatusInOrderByUpdatedAtAsc(List.of(
            WithdrawalQueueStatus.BROADCASTED,
            WithdrawalQueueStatus.CONFIRMING,
            WithdrawalQueueStatus.CONFIRMATION_FAILED
        ))) {
            if (item.status() == WithdrawalQueueStatus.CONFIRMATION_FAILED
                && item.nextConfirmationAttemptAt() != null
                && item.nextConfirmationAttemptAt().isAfter(clock.instant())) {
                continue;
            }
            try {
                confirmationMonitorService.check(item.withdrawalId());
            } catch (RuntimeException exception) {
                log.warn("Confirmation monitor failed for withdrawal {}", item.withdrawalId(), exception);
            }
        }
    }
}
