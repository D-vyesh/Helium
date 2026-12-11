package com.helium.core.app.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.app.api.LiveMarketDataModels.CandleResponse;
import com.helium.core.app.api.LiveMarketDataModels.MarketStatsResponse;
import com.helium.core.app.api.LiveMarketDataModels.TickerResponse;
import com.helium.core.app.api.LiveMarketDataModels.TradeResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.client.RestClient;

/**
 * The ticker and 24-hour stats must come from the live stream alone: when the REST refresh
 * fails (for example Binance rejecting the host), the markets page still needs prices.
 */
class LiveMarketDataStreamTickerTest {
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final LiveMarketDataCache cache = new LiveMarketDataCache(
        mock(RedisInfrastructureService.class), objectMapper, new SimpleMeterRegistry());
    private final MarketDataWebSocketHandler webSocketHandler = mock(MarketDataWebSocketHandler.class);
    private final LiveMarketDataService service = new LiveMarketDataService(
        new LiveMarketDataProperties(true, null, null, List.of("BTCUSDT", "ETHUSDT"), null, null, null,
            Duration.ofSeconds(20), 100, 80, 240, Duration.ofMinutes(5)),
        cache,
        webSocketHandler,
        objectMapper,
        RestClient.builder(),
        new SimpleMeterRegistry()
    );

    @Test
    void miniTickerCreatesTickerAndStatsWhenNoRestRefreshHasSucceeded() {
        service.handleStreamMessage(miniTicker("BTCUSDT", "49329.74", "47710.98", "49543.00", "46200.00", "408.13501", "19382277.87641490"));

        TickerResponse ticker = service.ticker("BTCUSDT").orElseThrow(() -> new AssertionError("no ticker after a miniTicker frame"));
        assertThat(ticker.lastPrice()).isEqualByComparingTo("49329.74");
        assertThat(ticker.openPrice24h()).isEqualByComparingTo("47710.98");
        assertThat(ticker.highPrice24h()).isEqualByComparingTo("49543.00");
        assertThat(ticker.lowPrice24h()).isEqualByComparingTo("46200.00");
        assertThat(ticker.volume24h()).isEqualByComparingTo("408.13501");
        assertThat(ticker.quoteVolume24h()).isEqualByComparingTo("19382277.87641490");
        assertThat(ticker.enabled()).isTrue();

        MarketStatsResponse stats = service.stats("BTCUSDT").orElseThrow(() -> new AssertionError("no stats after a miniTicker frame"));
        assertThat(stats.lastPrice()).isEqualByComparingTo("49329.74");
        assertThat(stats.priceChange()).isEqualByComparingTo("1618.76");
        assertThat(stats.priceChangePercent()).isCloseTo(new BigDecimal("3.393"), within(new BigDecimal("0.001")));
        // Binance's weighted average price is the quote volume over the base volume.
        assertThat(stats.weightedAveragePrice()).isCloseTo(new BigDecimal("47489.87"), within(new BigDecimal("0.01")));
        assertThat(stats.closeTime()).isEqualTo(Instant.ofEpochMilli(1_796_820_487_026L));
        assertThat(stats.openTime()).isEqualTo(Instant.ofEpochMilli(1_796_820_487_026L).minus(Duration.ofHours(24)));
    }

    @Test
    void miniTickerKeepsBookPricesAndTradeCountFromTheRestTicker() {
        cache.putTicker("BTCUSDT", new TickerResponse("BTCUSDT", new BigDecimal("48000"), new BigDecimal("47000"),
            new BigDecimal("48500"), new BigDecimal("46000"), new BigDecimal("400"), new BigDecimal("19000000"), 1234,
            new BigDecimal("47999.5"), new BigDecimal("48000.5"), BigDecimal.ONE, true, Instant.now()), Duration.ofSeconds(20));

        service.handleStreamMessage(miniTicker("BTCUSDT", "48100.00", "47000.00", "48500.00", "46000.00", "401", "19100000"));

        TickerResponse ticker = service.ticker("BTCUSDT").orElseThrow();
        assertThat(ticker.lastPrice()).isEqualByComparingTo("48100.00");
        assertThat(ticker.bestBid()).isEqualByComparingTo("47999.5");
        assertThat(ticker.bestAsk()).isEqualByComparingTo("48000.5");
        assertThat(ticker.tradeCount24h()).isEqualTo(1234);
    }

    @Test
    void ignoresMiniTickerForMarketsItDoesNotServe() {
        service.handleStreamMessage(miniTicker("DOGEUSDT", "0.31", "0.30", "0.32", "0.29", "1000", "310"));

        assertThat(service.ticker("DOGEUSDT")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aggTradeUpdatesLastPriceImmediatelyAndFlushesCompactTradeDelta() {
        when(webSocketHandler.hasSubscribers("ALL/TICKERS")).thenReturn(true);
        service.handleStreamMessage(miniTicker("BTCUSDT", "64000.00", "63000.00", "64500.00", "62500.00", "500", "32000000"));
        service.flushBroadcasts(false, true);

        // Newer aggTrade pushes lastPrice above the 24h high
        service.handleStreamMessage(aggTrade("BTCUSDT", 9001L, "64750.25", "0.15", 1_796_820_488_500L, false));
        service.handleStreamMessage(aggTrade("BTCUSDT", 9002L, "64755.50", "0.20", 1_796_820_488_600L, true));

        TickerResponse ticker = service.ticker("BTCUSDT").orElseThrow();
        assertThat(ticker.lastPrice()).isEqualByComparingTo("64755.50");
        assertThat(ticker.highPrice24h()).isEqualByComparingTo("64755.50");
        assertThat(ticker.tradeCount24h()).isEqualTo(2L);

        // An older miniTicker (1s cadence) must NOT snap lastPrice backwards
        service.handleStreamMessage(miniTicker("BTCUSDT", "64100.00", "63000.00", "64500.00", "62500.00", "501", "32100000"));
        assertThat(service.ticker("BTCUSDT").orElseThrow().lastPrice()).isEqualByComparingTo("64755.50");

        service.flushBroadcasts(false, true);

        ArgumentCaptor<Object> deltaCaptor = ArgumentCaptor.forClass(Object.class);
        verify(webSocketHandler).broadcast(eq("BTCUSDT/TRADES"), eq("trade_delta"), deltaCaptor.capture());
        List<TradeResponse> delta = (List<TradeResponse>) deltaCaptor.getValue();
        assertThat(delta).hasSize(2);
        assertThat(delta.get(0).price()).isEqualByComparingTo("64755.50");
        assertThat(delta.get(1).price()).isEqualByComparingTo("64750.25");
    }

    @Test
    void klineFrameFlushesSingleCandleDeltaInsteadOfFullArray() {
        service.handleStreamMessage("""
            {"stream":"btcusdt@kline_1m","data":{"e":"kline","E":1796820488000,"s":"BTCUSDT","k":{"t":1796820480000,"T":1796820539999,"s":"BTCUSDT","i":"1m","o":"64000.00","c":"64123.45","h":"64200.00","l":"63990.00","v":"12.5","n":42,"x":false,"q":"801000.00"}}}
            """);
        service.flushBroadcasts(false, false);

        ArgumentCaptor<Object> candleCaptor = ArgumentCaptor.forClass(Object.class);
        verify(webSocketHandler).broadcast(eq("BTCUSDT/CANDLES"), eq("candle"), candleCaptor.capture());
        assertThat(candleCaptor.getValue()).isInstanceOf(CandleResponse.class);
        CandleResponse candle = (CandleResponse) candleCaptor.getValue();
        assertThat(candle.close()).isEqualByComparingTo("64123.45");
    }

    private static String miniTicker(String symbol, String close, String open, String high, String low, String volume, String quoteVolume) {
        return """
            {"stream":"%s@miniTicker","data":{"e":"24hrMiniTicker","E":1796820487026,"s":"%s","c":"%s","o":"%s","h":"%s","l":"%s","v":"%s","q":"%s"}}
            """.formatted(symbol.toLowerCase(), symbol, close, open, high, low, volume, quoteVolume);
    }

    private static String aggTrade(String symbol, long aggId, String price, String qty, long tradeTimeMs, boolean buyerMaker) {
        return """
            {"stream":"%s@aggTrade","data":{"e":"aggTrade","E":%d,"s":"%s","a":%d,"p":"%s","q":"%s","T":%d,"m":%s}}
            """.formatted(symbol.toLowerCase(), tradeTimeMs, symbol, aggId, price, qty, tradeTimeMs, buyerMaker);
    }
}
