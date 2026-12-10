package com.helium.core.app.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.connection.RedisConnectionFactory;

class RedisWebSocketFanoutListenerTest {
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final MarketDataWebSocketHandler marketDataHandler = mock(MarketDataWebSocketHandler.class);
    private final TradingWebSocketHandler tradingHandler = mock(TradingWebSocketHandler.class);
    private final NotificationWebSocketHandler notificationHandler = mock(NotificationWebSocketHandler.class);
    private final RedisInfrastructureService redis = mock(RedisInfrastructureService.class);

    @SuppressWarnings("unchecked")
    private RedisWebSocketFanoutListener createListener(String instanceId) {
        when(redis.instanceId()).thenReturn(instanceId);
        ObjectProvider<RedisConnectionFactory> noRedis = mock(ObjectProvider.class);
        return new RedisWebSocketFanoutListener(
            noRedis, redis, objectMapper, marketDataHandler, tradingHandler, notificationHandler);
    }

    @Test
    void routesCrossPodTradingNotificationAndMarketEventsToMatchingHandler() {
        RedisWebSocketFanoutListener listener = createListener("pod-b");
        UUID userId = UUID.randomUUID();

        listener.dispatchMessage(
            "helium:websocket:trading:" + userId,
            "{\"originInstanceId\":\"pod-a\",\"eventType\":\"order\",\"payload\":{\"status\":\"FILLED\"}}"
        );
        listener.dispatchMessage(
            "helium:websocket:notifications:" + userId,
            "{\"originInstanceId\":\"pod-a\",\"eventType\":\"unread-count\",\"payload\":{\"unread\":3}}"
        );
        listener.dispatchMessage(
            "helium:websocket:BTCUSDT/TRADES",
            "{\"originInstanceId\":\"pod-a\",\"eventType\":\"PublicTradeRecorded\",\"payload\":{\"market\":\"BTCUSDT\"}}"
        );

        verify(tradingHandler).broadcast(eq(userId), eq("order"), any());
        verify(notificationHandler).broadcast(eq(userId), eq("unread-count"), any());
        verify(marketDataHandler).broadcast(eq("BTCUSDT/TRADES"), eq("PublicTradeRecorded"), any());
    }

    @Test
    void ignoresMessagesOriginatedFromSamePodInstance() {
        RedisWebSocketFanoutListener listener = createListener("pod-a");
        UUID userId = UUID.randomUUID();

        listener.dispatchMessage(
            "helium:websocket:trading:" + userId,
            "{\"originInstanceId\":\"pod-a\",\"eventType\":\"order\",\"payload\":{\"status\":\"OPEN\"}}"
        );

        verifyNoInteractions(tradingHandler, notificationHandler, marketDataHandler);
    }
}
