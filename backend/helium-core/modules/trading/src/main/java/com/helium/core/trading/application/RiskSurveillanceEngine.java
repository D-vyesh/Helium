package com.helium.core.trading.application;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import com.helium.core.outbox.application.OutboxPublisher;
import com.helium.core.trading.domain.OrderStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RiskSurveillanceEngine {
    private static final Logger log = LoggerFactory.getLogger(RiskSurveillanceEngine.class);

    // Track order creation timestamps for Spoofing detection
    private final Map<UUID, Long> orderCreationTimes = new ConcurrentHashMap<>();
    private final OutboxPublisher outboxPublisher;
    private final TradingAuditPublisher auditPublisher;
    private final TransactionTemplate isolatedTransaction;

    public RiskSurveillanceEngine(
        OutboxPublisher outboxPublisher,
        TradingAuditPublisher auditPublisher,
        PlatformTransactionManager transactionManager
    ) {
        this.outboxPublisher = outboxPublisher;
        this.auditPublisher = auditPublisher;
        this.isolatedTransaction = new TransactionTemplate(transactionManager);
        this.isolatedTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Surveillance runs after matching and settlement have committed (from after-commit
     * callbacks). Its alert and audit writes therefore get their own transaction, and any failure
     * is logged instead of thrown: a surveillance problem must never surface as a failed order or
     * skip the remaining after-commit work for the trade.
     */
    private void recordAlert(String description, Runnable writes) {
        try {
            isolatedTransaction.executeWithoutResult(status -> writes.run());
        } catch (RuntimeException exception) {
            log.error("RISK ALERT could not be recorded ({}); continuing", description, exception);
        }
    }

    public void recordOrderCreation(UUID orderId) {
        orderCreationTimes.put(orderId, System.currentTimeMillis());
    }

    public void analyzeExecutionForWashTrading(UUID makerId, UUID takerId, String marketId, String tradeId, UUID makerOrderId, UUID takerOrderId) {
        if (makerId == null || !makerId.equals(takerId)) {
            return;
        }
        log.error("RISK ALERT: Wash Trading Detected! User {} matched against their own order in market {}. Trade ID: {}",
            makerId, marketId, tradeId);
        recordAlert("wash trading " + tradeId, () -> {
            outboxPublisher.publish(
                "RISK",
                makerId.toString(),
                "TRADING.RISK_ALERT",
                "{\"type\":\"WASH_TRADING\", \"userId\":\"" + makerId + "\", \"marketId\":\"" + marketId + "\", \"tradeId\":\"" + tradeId + "\"}"
            );
            auditPublisher.publish(makerOrderId, OrderStatus.SUSPICIOUS, "SYSTEM_RISK", "Wash trading detected. Trade ID: " + tradeId);
            auditPublisher.publish(takerOrderId, OrderStatus.SUSPICIOUS, "SYSTEM_RISK", "Wash trading detected. Trade ID: " + tradeId);
        });
    }

    public void analyzeCancellationForSpoofing(UUID orderId, UUID userId, String marketId) {
        Long creationTime = orderCreationTimes.remove(orderId);
        if (creationTime == null) {
            return;
        }
        long lifetime = System.currentTimeMillis() - creationTime;
        // If order was cancelled in under 50ms without execution, flag as potential spoofing
        if (lifetime >= 50) {
            return;
        }
        log.warn("RISK ALERT: Potential Spoofing Detected. Order {} in market {} by user {} cancelled after {}ms",
            orderId, marketId, userId, lifetime);
        recordAlert("spoofing " + orderId, () -> {
            outboxPublisher.publish(
                "RISK",
                userId.toString(),
                "TRADING.RISK_ALERT",
                "{\"type\":\"SPOOFING\", \"userId\":\"" + userId + "\", \"marketId\":\"" + marketId + "\", \"orderId\":\"" + orderId + "\"}"
            );
            auditPublisher.publish(orderId, OrderStatus.SUSPICIOUS, "SYSTEM_RISK", "Potential spoofing detected. Lifetime: " + lifetime + "ms");
        });
    }

    /** Forget an order that the engine cancelled itself (IOC/FOK/MARKET remainder, self-trade). */
    public void forgetOrder(UUID orderId) {
        orderCreationTimes.remove(orderId);
    }

    public void analyzeForLayering(UUID userId, String marketId, int concurrentOrdersOnSameSide) {
        if (concurrentOrdersOnSameSide > 5) {
            log.warn("RISK ALERT: Potential Layering. User {} placed {} orders on the same side in market {}", 
                userId, concurrentOrdersOnSameSide, marketId);
            // In a real system: monitor for subsequent cancellations of these layered orders
        }
    }

    public void detectInsiderTrading(UUID userId, String assetCode, java.math.BigDecimal volumeUsd) {
        // Mock detection: flags large volume anomalies before a new listing
        if (volumeUsd.compareTo(new java.math.BigDecimal("1000000.00")) > 0) {
            log.error("SURVEILLANCE ALERT: Unusual high volume ({} USD) detected for user {} on asset {}. Flagging for insider trading review.", 
                volumeUsd, userId, assetCode);
        }
    }

    @Scheduled(fixedRate = 3600000)
    public void flushOrderCreationTimes() {
        log.info("RiskSurveillanceEngine: Flushing {} order creation times from memory to prevent leaks", orderCreationTimes.size());
        orderCreationTimes.clear();
    }
}
