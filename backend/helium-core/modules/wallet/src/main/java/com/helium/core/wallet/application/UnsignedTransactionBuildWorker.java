package com.helium.core.wallet.application;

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
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Opt-in durable worker using SKIP LOCKED queues to build unsigned transaction drafts. */
@Component
@ConditionalOnProperty(name = "helium.wallet.builder.worker.enabled", havingValue = "true")
public class UnsignedTransactionBuildWorker {
    private static final Logger log = LoggerFactory.getLogger(UnsignedTransactionBuildWorker.class);
    private static final UUID SENTINEL_ID = new UUID(0L, 0L);

    private final WithdrawalQueueRepository queueRepository;
    private final UnsignedTransactionBuildService buildService;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public UnsignedTransactionBuildWorker(
        WithdrawalQueueRepository queueRepository,
        UnsignedTransactionBuildService buildService,
        Clock clock
    ) {
        this(queueRepository, buildService, clock, null);
    }

    @Autowired
    public UnsignedTransactionBuildWorker(
        WithdrawalQueueRepository queueRepository,
        UnsignedTransactionBuildService buildService,
        Clock clock,
        PlatformTransactionManager transactionManager
    ) {
        this.queueRepository = queueRepository;
        this.buildService = buildService;
        this.clock = clock;
        this.transactionTemplate = transactionManager != null ? new TransactionTemplate(transactionManager) : null;
    }

    @Scheduled(fixedDelayString = "${helium.wallet.builder.worker.poll-interval-ms:5000}")
    public void buildReadyWithdrawals() {
        if (transactionTemplate == null) {
            processFallback(WithdrawalQueueStatus.WAITING_SIGN, false);
            processFallback(WithdrawalQueueStatus.BUILD_FAILED, true);
            return;
        }
        List<UUID> seen = new ArrayList<>();
        seen.add(SENTINEL_ID);
        for (int i = 0; i < 50; i++) {
            UUID claimed = transactionTemplate.execute(status -> {
                Optional<UUID> next = queueRepository.claimNextForBuild(clock.instant(), seen);
                if (next.isEmpty()) {
                    return null;
                }
                UUID id = next.get();
                try {
                    buildService.build(id, FeeTier.MEDIUM);
                } catch (RuntimeException exception) {
                    log.warn("Unsigned transaction build failed for withdrawal {}", id, exception);
                }
                return id;
            });
            if (claimed == null) {
                break;
            }
            seen.add(claimed);
        }
    }

    private void processFallback(WithdrawalQueueStatus status, boolean honorBackoff) {
        for (WithdrawalQueueItem item : queueRepository.findTop50ByStatusOrderByUpdatedAtAsc(status)) {
            if (honorBackoff && item.nextBuildAttemptAt() != null && item.nextBuildAttemptAt().isAfter(clock.instant())) {
                continue;
            }
            try {
                buildService.build(item.withdrawalId(), FeeTier.MEDIUM);
            } catch (RuntimeException exception) {
                log.warn("Unsigned transaction build failed for withdrawal {}", item.withdrawalId(), exception);
            }
        }
    }
}
