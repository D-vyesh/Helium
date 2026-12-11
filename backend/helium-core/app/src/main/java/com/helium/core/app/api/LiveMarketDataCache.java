package com.helium.core.app.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.app.api.LiveMarketDataModels.CandleResponse;
import com.helium.core.app.api.LiveMarketDataModels.MarketStatsResponse;
import com.helium.core.app.api.LiveMarketDataModels.MarketView;
import com.helium.core.app.api.LiveMarketDataModels.OrderBookResponse;
import com.helium.core.app.api.LiveMarketDataModels.StreamStatusResponse;
import com.helium.core.app.api.LiveMarketDataModels.TickerResponse;
import com.helium.core.app.api.LiveMarketDataModels.TradeResponse;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;
import java.util.function.Predicate;
import org.springframework.lang.Nullable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
class LiveMarketDataCache {
    private static final TypeReference<List<MarketView>> MARKETS = new TypeReference<>() {};
    private static final TypeReference<List<TradeResponse>> TRADES = new TypeReference<>() {};
    private static final TypeReference<List<CandleResponse>> CANDLES = new TypeReference<>() {};

    private static final long REDIS_LOCAL_FILL_TTL_MS = 2_000L;

    private final RedisInfrastructureService redis;
    private final ObjectMapper objectMapper;
    private final Counter hits;
    private final Counter misses;
    private final ConcurrentMap<String, CachedEntry> localObjects = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, PendingRedisWrite> pendingRedisWrites = new ConcurrentHashMap<>();

    LiveMarketDataCache(RedisInfrastructureService redis, ObjectMapper objectMapper, MeterRegistry meterRegistry) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.hits = Counter.builder("helium_market_cache_hits_total").register(meterRegistry);
        this.misses = Counter.builder("helium_market_cache_misses_total").register(meterRegistry);
    }

    void putMarkets(List<MarketView> markets, Duration ttl) {
        put("markets", markets, ttl);
    }

    List<MarketView> markets() {
        return get("markets", MARKETS).orElse(List.of());
    }

    void putTicker(String symbol, TickerResponse ticker, Duration ttl) {
        put("ticker:" + symbol, ticker, ttl);
    }

    /** Updates local memory immediately and coalesces the Redis write onto the background flusher. */
    void putTickerHot(String symbol, TickerResponse ticker, Duration ttl) {
        putHot("ticker:" + symbol, ticker, ttl);
    }

    Optional<TickerResponse> ticker(String symbol) {
        return get("ticker:" + symbol, TickerResponse.class);
    }

    void putStats(String symbol, MarketStatsResponse stats, Duration ttl) {
        put("stats:" + symbol, stats, ttl);
    }

    void putStatsHot(String symbol, MarketStatsResponse stats, Duration ttl) {
        putHot("stats:" + symbol, stats, ttl);
    }

    Optional<MarketStatsResponse> stats(String symbol) {
        return get("stats:" + symbol, MarketStatsResponse.class);
    }

    void putOrderBook(String symbol, OrderBookResponse orderBook, Duration ttl) {
        put("orderbook:" + symbol, orderBook, ttl);
    }

    void putOrderBookHot(String symbol, OrderBookResponse orderBook, Duration ttl) {
        putHot("orderbook:" + symbol, orderBook, ttl);
    }

    Optional<OrderBookResponse> orderBook(String symbol) {
        return get("orderbook:" + symbol, OrderBookResponse.class);
    }

    void putTrades(String symbol, List<TradeResponse> trades, Duration ttl) {
        put("trades:" + symbol, trades, ttl);
    }

    void putTradesHot(String symbol, List<TradeResponse> trades, Duration ttl) {
        putHot("trades:" + symbol, trades, ttl);
    }

    List<TradeResponse> trades(String symbol) {
        return get("trades:" + symbol, TRADES).orElse(List.of());
    }

    void putCandles(String symbol, String interval, List<CandleResponse> candles, Duration ttl) {
        put("candles:" + symbol + ":" + interval, candles, ttl);
    }

    void putCandlesHot(String symbol, String interval, List<CandleResponse> candles, Duration ttl) {
        putHot("candles:" + symbol + ":" + interval, candles, ttl);
    }

    List<CandleResponse> candles(String symbol, String interval) {
        return get("candles:" + symbol + ":" + interval, CANDLES).orElse(List.of());
    }

    /** Candles fetched on demand from Binance REST for a given interval (any interval, any limit). */
    void putHistoricalCandles(String symbol, String interval, List<CandleResponse> candles, Duration ttl) {
        put("candles-rest:" + symbol + ":" + interval, candles, ttl);
    }

    List<CandleResponse> historicalCandles(String symbol, String interval) {
        return get("candles-rest:" + symbol + ":" + interval, CANDLES).orElse(List.of());
    }

    void putStatus(StreamStatusResponse status, Duration ttl) {
        put("status", status, ttl);
    }

    void putStatusHot(StreamStatusResponse status, Duration ttl) {
        putHot("status", status, ttl);
    }

    Optional<StreamStatusResponse> status() {
        return get("status", StreamStatusResponse.class);
    }

    private void put(String key, Object value, Duration ttl) {
        long expiresAt = System.currentTimeMillis() + Math.max(1L, ttl.toMillis());
        localObjects.put(key, new CachedEntry(value, expiresAt));
        pendingRedisWrites.remove(key);
        if (redis.enabled()) {
            redis.cacheMarketData("live:" + key, toJson(value), ttl);
        }
    }

    private void putHot(String key, Object value, Duration ttl) {
        long expiresAt = System.currentTimeMillis() + Math.max(1L, ttl.toMillis());
        localObjects.put(key, new CachedEntry(value, expiresAt));
        if (redis.enabled()) {
            pendingRedisWrites.put(key, new PendingRedisWrite(value, ttl));
        }
    }

    @Scheduled(fixedDelayString = "${HELIUM_MARKET_DATA_REDIS_FLUSH_MS:1000}")
    void flushHotWrites() {
        if (!redis.enabled() || pendingRedisWrites.isEmpty()) {
            return;
        }
        List<String> keys = new ArrayList<>(pendingRedisWrites.keySet());
        for (String key : keys) {
            PendingRedisWrite pending = pendingRedisWrites.remove(key);
            if (pending != null) {
                redis.cacheMarketData("live:" + key, toJson(pending.value()), pending.ttl());
            }
        }
    }

    private <T> Optional<T> get(String key, Class<T> type) {
        return getOrLoad(key, type::isInstance, raw -> fromJson(raw, type));
    }

    private <T> Optional<T> get(String key, TypeReference<T> type) {
        return getOrLoad(key, ignored -> true, raw -> fromJson(raw, type));
    }

    @SuppressWarnings("unchecked")
    private <T> Optional<T> getOrLoad(String key, Predicate<Object> typeCheck, Function<String, T> deserializer) {
        CachedEntry local = localEntry(key);
        if (local != null && typeCheck.test(local.value())) {
            hits.increment();
            return Optional.of((T) local.value());
        }
        Optional<String> fromRedis = redis.cachedMarketData("live:" + key);
        if (fromRedis.isPresent()) {
            T parsed = deserializer.apply(fromRedis.get());
            localObjects.put(key, new CachedEntry(parsed, System.currentTimeMillis() + REDIS_LOCAL_FILL_TTL_MS));
            hits.increment();
            return Optional.of(parsed);
        }
        misses.increment();
        return Optional.empty();
    }

    @Nullable
    private CachedEntry localEntry(String key) {
        CachedEntry entry = localObjects.get(key);
        if (entry == null) {
            return null;
        }
        if (entry.expiresAtMillis() < System.currentTimeMillis()) {
            localObjects.remove(key, entry);
            return null;
        }
        return entry;
    }

    private record CachedEntry(Object value, long expiresAtMillis) {}

    private record PendingRedisWrite(Object value, Duration ttl) {}

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("market cache serialization failed", exception);
        }
    }

    private <T> T fromJson(String value, Class<T> type) {
        try {
            return objectMapper.readValue(value, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("market cache deserialization failed", exception);
        }
    }

    private <T> T fromJson(String value, TypeReference<T> type) {
        try {
            return objectMapper.readValue(value, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("market cache deserialization failed", exception);
        }
    }
}
