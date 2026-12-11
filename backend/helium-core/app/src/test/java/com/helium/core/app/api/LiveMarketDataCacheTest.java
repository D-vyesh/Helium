package com.helium.core.app.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.helium.core.app.api.LiveMarketDataModels.BookOrderView;
import com.helium.core.app.api.LiveMarketDataModels.MarketView;
import com.helium.core.app.api.LiveMarketDataModels.OrderBookResponse;
import com.helium.core.app.api.LiveMarketDataModels.TickerResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.junit.jupiter.api.Test;

class LiveMarketDataCacheTest {
    private final LiveMarketDataCache cache = new LiveMarketDataCache(
        new RedisInfrastructureService(new ObjectProvider<>() {
            @Override
            public StringRedisTemplate getIfAvailable() {
                return null;
            }
        }),
        new ObjectMapper().registerModule(new JavaTimeModule()),
        new SimpleMeterRegistry()
    );

    @Test
    void storesLiveTickerAndOrderBookWithoutRedis() {
        TickerResponse ticker = new TickerResponse(
            "BTCUSDT",
            new BigDecimal("64000.12"),
            new BigDecimal("63000.00"),
            new BigDecimal("65000.00"),
            new BigDecimal("62000.00"),
            new BigDecimal("123.45"),
            new BigDecimal("7890000.12"),
            42,
            new BigDecimal("63999.99"),
            new BigDecimal("64000.01"),
            new BigDecimal("0.02"),
            true,
            Instant.parse("2026-07-10T00:00:00Z")
        );
        OrderBookResponse book = new OrderBookResponse(
            "BTCUSDT",
            100,
            List.of(new BookOrderView("63999.99", new BigDecimal("63999.99"), new BigDecimal("0.5"), 100)),
            List.of(new BookOrderView("64000.01", new BigDecimal("64000.01"), new BigDecimal("0.4"), 100)),
            Instant.parse("2026-07-10T00:00:01Z")
        );

        cache.putTicker("BTCUSDT", ticker, Duration.ofSeconds(5));
        cache.putOrderBook("BTCUSDT", book, Duration.ofSeconds(5));

        assertThat(cache.ticker("BTCUSDT")).contains(ticker);
        assertThat(cache.orderBook("BTCUSDT")).contains(book);
    }

    @Test
    void storesSupportedMarkets() {
        MarketView market = new MarketView(
            "ETHUSDT",
            "ETH",
            "USDT",
            8,
            8,
            new BigDecimal("0.0001"),
            new BigDecimal("5"),
            true,
            "BINANCE"
        );

        cache.putMarkets(List.of(market), Duration.ofSeconds(5));

        assertThat(cache.markets()).containsExactly(market);
    }

    @Test
    void localCacheHitSkipsRedisNetworkReadAndRedisFallbackPopulatesLocalCache() throws Exception {
        RedisInfrastructureService mockRedis = mock(RedisInfrastructureService.class);
        when(mockRedis.enabled()).thenReturn(true);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        LiveMarketDataCache localBackedCache = new LiveMarketDataCache(mockRedis, mapper, new SimpleMeterRegistry());

        TickerResponse ticker = new TickerResponse(
            "SOLUSDT",
            new BigDecimal("180.00"),
            new BigDecimal("175.00"),
            new BigDecimal("185.00"),
            new BigDecimal("170.00"),
            new BigDecimal("1000"),
            new BigDecimal("180000"),
            10,
            new BigDecimal("179.95"),
            new BigDecimal("180.05"),
            new BigDecimal("0.10"),
            true,
            Instant.parse("2026-07-10T00:00:00Z")
        );
        when(mockRedis.cachedMarketData("live:ticker:SOLUSDT"))
            .thenReturn(Optional.of(mapper.writeValueAsString(ticker)));

        // First read misses local cache and falls back to Redis
        assertThat(localBackedCache.ticker("SOLUSDT")).contains(ticker);
        // Second read hits local cache with no additional Redis call
        assertThat(localBackedCache.ticker("SOLUSDT")).contains(ticker);
        verify(mockRedis, times(1)).cachedMarketData("live:ticker:SOLUSDT");

        // Fresh put serves immediately from local cache without any Redis GET or SET when Redis disabled
        RedisInfrastructureService writeOnlyRedis = mock(RedisInfrastructureService.class);
        LiveMarketDataCache writeCache = new LiveMarketDataCache(writeOnlyRedis, mapper, new SimpleMeterRegistry());
        writeCache.putTicker("SOLUSDT", ticker, Duration.ofSeconds(10));
        assertThat(writeCache.ticker("SOLUSDT")).contains(ticker);
        verify(writeOnlyRedis, never()).cachedMarketData(any());
        verify(writeOnlyRedis, never()).cacheMarketData(any(), any(), any());
    }

    @Test
    void hotWritesUpdateLocalCacheWithoutSyncRedisAndCoalesceOnFlush() {
        RedisInfrastructureService mockRedis = mock(RedisInfrastructureService.class);
        when(mockRedis.enabled()).thenReturn(true);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        LiveMarketDataCache hotCache = new LiveMarketDataCache(mockRedis, mapper, new SimpleMeterRegistry());

        TickerResponse first = new TickerResponse(
            "BTCUSDT", new BigDecimal("64000.00"), new BigDecimal("63000.00"), new BigDecimal("65000.00"),
            new BigDecimal("62000.00"), new BigDecimal("100"), new BigDecimal("6400000"), 10,
            new BigDecimal("63999.00"), new BigDecimal("64001.00"), new BigDecimal("2.00"), true, Instant.now()
        );
        TickerResponse second = new TickerResponse(
            "BTCUSDT", new BigDecimal("64050.00"), new BigDecimal("63000.00"), new BigDecimal("65000.00"),
            new BigDecimal("62000.00"), new BigDecimal("101"), new BigDecimal("6464050"), 11,
            new BigDecimal("64049.00"), new BigDecimal("64051.00"), new BigDecimal("2.00"), true, Instant.now()
        );

        hotCache.putTickerHot("BTCUSDT", first, Duration.ofSeconds(20));
        hotCache.putTickerHot("BTCUSDT", second, Duration.ofSeconds(20));

        // Zero synchronous Redis calls on hot path; latest value served from memory immediately
        assertThat(hotCache.ticker("BTCUSDT")).contains(second);
        verify(mockRedis, never()).cacheMarketData(any(), any(), any());

        // Background flush coalesces both updates into a single Redis SET
        hotCache.flushHotWrites();
        verify(mockRedis, times(1)).cacheMarketData(any(), any(), any());
    }
}
