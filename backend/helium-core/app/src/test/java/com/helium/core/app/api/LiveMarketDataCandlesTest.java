package com.helium.core.app.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.app.api.LiveMarketDataModels.CandleResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class LiveMarketDataCandlesTest {
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final LiveMarketDataCache cache = new LiveMarketDataCache(
        mock(RedisInfrastructureService.class), objectMapper, new SimpleMeterRegistry());
    private final RecordingService service = new RecordingService(cache);

    @Test
    void mapsEveryAllowedIntervalToBinanceKlineCode() {
        assertThat(CandleIntervals.supported()).containsExactly("1m", "5m", "15m", "30m", "1H", "4H", "1D", "1W", "1M");
        assertThat(CandleIntervals.binance("1H")).isEqualTo("1h");
        assertThat(CandleIntervals.binance("4H")).isEqualTo("4h");
        assertThat(CandleIntervals.binance("1D")).isEqualTo("1d");
        assertThat(CandleIntervals.binance("1W")).isEqualTo("1w");
        assertThat(CandleIntervals.binance("1M")).isEqualTo("1M");
        assertThat(CandleIntervals.binance("15m")).isEqualTo("15m");
        assertThat(CandleIntervals.canonical("1h")).contains("1H");
        assertThat(CandleIntervals.canonical("1M")).contains("1M");
        assertThat(CandleIntervals.canonical("1m")).contains("1m");
        assertThat(CandleIntervals.canonical("2h")).isEmpty();
    }

    @Test
    void fetchesNonStreamIntervalOnDemandAndServesRepeatsFromCache() {
        List<CandleResponse> first = service.candles("BTC-USDT", "5m", null);
        List<CandleResponse> second = service.candles("BTCUSDT", "5m", 100);

        assertThat(service.fetches).containsExactly("BTCUSDT:5m:240");
        assertThat(first).hasSize(240).allMatch(candle -> candle.interval().equals("5m"));
        assertThat(second).hasSize(100);
        assertThat(second.get(99).openTime()).isEqualTo(first.get(239).openTime());
    }

    @Test
    void hourIntervalUsesCanonicalCodeInResponse() {
        List<CandleResponse> candles = service.candles("ETHUSDT", "1h", 10);

        assertThat(service.fetches).containsExactly("ETHUSDT:1H:10");
        assertThat(candles).hasSize(10).allMatch(candle -> candle.interval().equals("1H"));
    }

    @Test
    void largerLimitThanCachedTriggersFreshFetch() {
        service.candles("BTCUSDT", "1D", 50);
        service.candles("BTCUSDT", "1D", 500);

        assertThat(service.fetches).containsExactly("BTCUSDT:1D:50", "BTCUSDT:1D:500");
    }

    @Test
    void oneMinuteCandlesComeFromStreamCacheWhenItHasEnough() {
        cache.putCandles("BTCUSDT", "1m", sampleCandles("BTCUSDT", "1m", 300), Duration.ofMinutes(1));

        List<CandleResponse> candles = service.candles("BTCUSDT", "1m", 120);

        assertThat(candles).hasSize(120);
        assertThat(service.fetches).isEmpty();
    }

    @Test
    void rejectsUnsupportedIntervalAndOutOfRangeLimit() {
        assertThatThrownBy(() -> service.candles("BTCUSDT", "2h", null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("unsupported candle interval");
        assertThatThrownBy(() -> service.candles("BTCUSDT", "5m", 1001))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("limit");
        assertThatThrownBy(() -> service.candles("BTCUSDT", "5m", 0))
            .isInstanceOf(IllegalArgumentException.class);
    }

    private static List<CandleResponse> sampleCandles(String symbol, String interval, int count) {
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        Duration length = CandleIntervals.length(interval);
        return IntStream.range(0, count)
            .mapToObj(index -> new CandleResponse(symbol, interval,
                start.plus(length.multipliedBy(index)), start.plus(length.multipliedBy(index + 1)).minusMillis(1),
                BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TWO, BigDecimal.ONE, BigDecimal.TEN, 5, true))
            .toList();
    }

    private static final class RecordingService extends LiveMarketDataService {
        private final List<String> fetches = new ArrayList<>();

        RecordingService(LiveMarketDataCache cache) {
            super(
                new LiveMarketDataProperties(true, null, null, List.of("BTCUSDT", "ETHUSDT"), null, null, null,
                    Duration.ofSeconds(20), 100, 80, 240, Duration.ofMinutes(5)),
                cache,
                mock(MarketDataWebSocketHandler.class),
                new ObjectMapper().findAndRegisterModules(),
                RestClient.builder(),
                new SimpleMeterRegistry()
            );
        }

        @Override
        List<CandleResponse> fetchCandles(String symbol, String canonicalInterval, int limit) {
            fetches.add(symbol + ":" + canonicalInterval + ":" + limit);
            return sampleCandles(symbol, canonicalInterval, limit);
        }
    }
}
