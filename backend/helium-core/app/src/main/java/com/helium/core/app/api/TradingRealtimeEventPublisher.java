package com.helium.core.app.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.trading.application.TradingOrderChangedEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class TradingRealtimeEventPublisher {
    private final TradingWebSocketHandler webSocketHandler;
    @Nullable
    private final RedisInfrastructureService redis;
    @Nullable
    private final ObjectMapper objectMapper;

    public TradingRealtimeEventPublisher(TradingWebSocketHandler webSocketHandler) {
        this(webSocketHandler, null, null);
    }

    @Autowired
    public TradingRealtimeEventPublisher(
        TradingWebSocketHandler webSocketHandler,
        @Nullable RedisInfrastructureService redis,
        @Nullable ObjectMapper objectMapper
    ) {
        this.webSocketHandler = webSocketHandler;
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void orderChangedAfterCommit(TradingOrderChangedEvent event) {
        OrderChangedPayload payload = new OrderChangedPayload(event.orderId(), event.status().name());
        webSocketHandler.broadcast(event.userId(), "order", payload);
        if (redis != null && objectMapper != null) {
            redis.publishWebSocketFanoutEvent("trading:" + event.userId(), objectMapper, "order", payload);
        }
    }

    private record OrderChangedPayload(Object orderId, String status) {}
}
