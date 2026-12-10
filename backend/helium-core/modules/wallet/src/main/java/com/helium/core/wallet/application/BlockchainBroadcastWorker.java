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

@Component
@ConditionalOnProperty(name = "helium.wallet.broadcast.worker.enabled", havingValue = "true")
public class BlockchainBroadcastWorker {
    private static final Logger log = LoggerFactory.getLogger(BlockchainBroadcastWorker.class);
    private static final UUID SENTINEL_ID = new UUID(0L, 0L);

    private final WithdrawalQueueRepository queueRepository;
    private final BlockchainBroadcastOrchestrator broadcastOrchestrator;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public BlockchainBroadcastWorker(
        WithdrawalQueueRepository queueRepository,
        BlockchainBroadcastOrchestrator broadcastOrchestrator,
        Clock clock
    ) {
        this(queueRepository, broadcastOrchestrator, clock, null);
    }

    @Autowired
    public BlockchainBroadcastWorker(
        WithdrawalQueueRepository queueRepository,
        BlockchainBroadcastOrchestrator broadcastOrchestrator,
        Clock clock,
        PlatformTransactionManager transactionManager
    ) {
        this.queueRepository = queueRepository;
        this.broadcastOrchestrator = broadcastOrchestrator;
        this.clock = clock;
        this.transactionTemplate = transactionManager != null ? new TransactionTemplate(transactionManager) : null;
    }

    @Scheduled(fixedDelayString = "${helium.wallet.broadcast.worker.poll-interval-ms:5000}")
    public void broadcastReadyWithdrawals() {
        if (transactionTemplate == null) {
            processFallback();
            return;
        }
        List<UUID> seen = new ArrayList<>();
        seen.add(SENTINEL_ID);
        for (int i = 0; i < 50; i++) {
            UUID claimed = transactionTemplate.execute(status -> {
                Optional<UUID> next = queueRepository.claimNextForBroadcast(clock.instant(), seen);
                if (next.isEmpty()) {
                    return null;
                }
                UUID id = next.get();
                try {
                    broadcastOrchestrator.broadcast(id);
                } catch (RuntimeException exception) {
                    log.warn("Blockchain broadcast failed for withdrawal {}", id, exception);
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
            WithdrawalQueueStatus.WAITING_BROADCAST,
            WithdrawalQueueStatus.BROADCAST_FAILED
        ))) {
            if (item.status() == WithdrawalQueueStatus.BROADCAST_FAILED
                && item.nextBroadcastAttemptAt() != null
                && item.nextBroadcastAttemptAt().isAfter(clock.instant())) {
                continue;
            }
            try {
                broadcastOrchestrator.broadcast(item.withdrawalId());
            } catch (RuntimeException exception) {
                log.warn("Blockchain broadcast failed for withdrawal {}", item.withdrawalId(), exception);
            }
        }
    }
}
