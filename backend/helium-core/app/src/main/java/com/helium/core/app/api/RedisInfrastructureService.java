package com.helium.core.app.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
public class RedisInfrastructureService {
    private final Optional<StringRedisTemplate> redisTemplate;
    private final String instanceId = UUID.randomUUID().toString();

    public RedisInfrastructureService(ObjectProvider<StringRedisTemplate> redisTemplate) {
        this.redisTemplate = Optional.ofNullable(redisTemplate.getIfAvailable());
    }

    public String instanceId() {
        return instanceId;
    }

    public void cacheMarketData(String key, String payload, Duration ttl) {
        try {
            redisTemplate.ifPresent(template -> template.opsForValue().set("helium:market-data:" + key, payload, ttl));
        } catch (DataAccessException exception) {
            // Redis is optional for non-Redis integration tests.
        }
    }

    public Optional<String> cachedMarketData(String key) {
        try {
            return redisTemplate.map(template -> template.opsForValue().get("helium:market-data:" + key));
        } catch (DataAccessException exception) {
            return Optional.empty();
        }
    }

    public void publishWebSocketFanout(String topic, String payload) {
        try {
            redisTemplate.ifPresent(template -> template.convertAndSend("helium:websocket:" + topic, payload));
        } catch (DataAccessException exception) {
            // Local websocket delivery continues without Redis fanout.
        }
    }

    public void publishWebSocketFanoutEvent(String topic, ObjectMapper objectMapper, String eventType, Object payload) {
        if (redisTemplate.isEmpty()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(new FanoutEnvelope(instanceId, eventType, payload));
            publishWebSocketFanout(topic, json);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to serialize websocket fanout payload", exception);
        }
    }

    public boolean enabled() {
        return redisTemplate.isPresent();
    }

    public record FanoutEnvelope(String originInstanceId, String eventType, Object payload) {}
}
