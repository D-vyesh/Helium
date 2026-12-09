package com.helium.core.trading.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.helium.core.outbox.application.OutboxPublisher;
import com.helium.core.trading.domain.OrderStatus;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

class RiskSurveillanceEngineTest {
    private final OutboxPublisher outboxPublisher = mock(OutboxPublisher.class);
    private final TradingAuditPublisher auditPublisher = mock(TradingAuditPublisher.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final RiskSurveillanceEngine engine = new RiskSurveillanceEngine(outboxPublisher, auditPublisher, transactionManager);

    @Test
    void failingSuspiciousAuditWriteNeverEscapesAfterMatchingCommitted() {
        UUID user = UUID.randomUUID();
        doThrow(new DataIntegrityViolationException("ck_trading_order_history_status"))
            .when(auditPublisher).publish(any(), any(), anyString(), anyString());

        assertThatCode(() -> engine.analyzeExecutionForWashTrading(user, user, "BTC-USDT", "exec-1",
            UUID.randomUUID(), UUID.randomUUID())).doesNotThrowAnyException();

        verify(auditPublisher).publish(any(), org.mockito.ArgumentMatchers.eq(OrderStatus.SUSPICIOUS), anyString(), anyString());
        verify(transactionManager).getTransaction(org.mockito.ArgumentMatchers.argThat(
            (TransactionDefinition definition) -> definition.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW));
    }

    @Test
    void differentUsersAreNotWashTrading() {
        engine.analyzeExecutionForWashTrading(UUID.randomUUID(), UUID.randomUUID(), "BTC-USDT", "exec-2",
            UUID.randomUUID(), UUID.randomUUID());

        verify(outboxPublisher, never()).publish(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void engineCancelledOrdersAreNotAnalysedForSpoofing() {
        UUID orderId = UUID.randomUUID();
        engine.recordOrderCreation(orderId);
        engine.forgetOrder(orderId);

        engine.analyzeCancellationForSpoofing(orderId, UUID.randomUUID(), "BTC-USDT");

        verify(outboxPublisher, never()).publish(anyString(), anyString(), anyString(), anyString());
    }
}
