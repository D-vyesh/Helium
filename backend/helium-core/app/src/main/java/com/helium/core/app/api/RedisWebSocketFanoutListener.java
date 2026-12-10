package com.helium.core.app.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * Subscribes to Redis pub/sub WebSocket fanout events across backend pods so
 * multi-replica deployments and zero-downtime rolling updates never drop
 * market-data, trading, or notification pushes.
 */
@Configuration
public class RedisWebSocketFanoutListener {
    private static final Logger log = LoggerFactory.getLogger(RedisWebSocketFanoutListener.class);
    private static final String CHANNEL_PREFIX = "helium:websocket:";

    private final RedisInfrastructureService redis;
    private final ObjectMapper objectMapper;
    private final MarketDataWebSocketHandler marketDataHandler;
    private final TradingWebSocketHandler tradingHandler;
    private final NotificationWebSocketHandler notificationHandler;
    private final RedisMessageListenerContainer container;

    public RedisWebSocketFanoutListener(
        ObjectProvider<RedisConnectionFactory> connectionFactoryProvider,
        RedisInfrastructureService redis,
        ObjectMapper objectMapper,
        MarketDataWebSocketHandler marketDataHandler,
        TradingWebSocketHandler tradingHandler,
        NotificationWebSocketHandler notificationHandler
    ) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.marketDataHandler = marketDataHandler;
        this.tradingHandler = tradingHandler;
        this.notificationHandler = notificationHandler;

        RedisConnectionFactory factory = connectionFactoryProvider.getIfAvailable();
        if (factory == null) {
            this.container = null;
            log.info("Redis not available — WebSocket cross-pod fanout listener disabled");
            return;
        }

        this.container = new RedisMessageListenerContainer();
        this.container.setConnectionFactory(factory);
        this.container.addMessageListener(new FanoutListener(), new PatternTopic(CHANNEL_PREFIX + "*"));
        try {
            this.container.afterPropertiesSet();
            this.container.start();
            log.info("Redis WebSocket fanout listener started on pattern={}*", CHANNEL_PREFIX);
        } catch (Exception exception) {
            log.warn("Failed to start Redis WebSocket fanout listener: {}", exception.getMessage());
        }
    }

    void dispatchMessage(String channel, String body) {
        if (channel == null || !channel.startsWith(CHANNEL_PREFIX)) {
            return;
        }
        String topic = channel.substring(CHANNEL_PREFIX.length());
        try {
            JsonNode root = objectMapper.readTree(body);
            String originInstanceId = root.path("originInstanceId").asText("");
            if (redis.instanceId().equals(originInstanceId)) {
                return;
            }
            String eventType = root.path("eventType").asText("");
            if (eventType.isBlank()) {
                return;
            }
            JsonNode payloadNode = root.get("payload");
            Object payload = payloadNode == null || payloadNode.isNull() ? null : payloadNode;
            if (topic.startsWith("trading:")) {
                UUID userId = UUID.fromString(topic.substring("trading:".length()));
                tradingHandler.broadcast(userId, eventType, payload);
            } else if (topic.startsWith("notifications:")) {
                UUID userId = UUID.fromString(topic.substring("notifications:".length()));
                notificationHandler.broadcast(userId, eventType, payload);
            } else {
                marketDataHandler.broadcast(topic, eventType, payload);
            }
        } catch (Exception exception) {
            log.warn("Unable to dispatch Redis WebSocket fanout message on topic={}: {}", topic, exception.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        if (container != null) {
            container.stop();
        }
    }

    private final class FanoutListener implements MessageListener {
        @Override
        public void onMessage(Message message, byte[] pattern) {
            String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
            String body = new String(message.getBody(), StandardCharsets.UTF_8);
            dispatchMessage(channel, body);
        }
    }
}
