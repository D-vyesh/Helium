package com.helium.core.app.api;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "helium.market-data.live")
public record LiveMarketDataProperties(
    boolean enabled,
    String restBaseUrl,
    String websocketBaseUrl,
    List<String> symbols,
    Duration restTimeout,
    Duration reconnectInitialDelay,
    Duration reconnectMaxDelay,
    Duration cacheTtl,
    int orderBookLimit,
    int tradeLimit,
    int candleLimit,
    Duration historicalCandleTtl,
    long broadcastIntervalMs,
    long orderBookBroadcastIntervalMs,
    long allTickersBroadcastIntervalMs,
    int orderBookBroadcastDepth
) {
    @ConstructorBinding
    public LiveMarketDataProperties {
        if (restBaseUrl == null || restBaseUrl.isBlank()) {
            restBaseUrl = "https://api.binance.com";
        }
        if (websocketBaseUrl == null || websocketBaseUrl.isBlank()) {
            websocketBaseUrl = "wss://stream.binance.com:9443";
        }
        if (symbols == null || symbols.isEmpty()) {
            symbols = List.of("BTCUSDT", "ETHUSDT", "SOLUSDT");
        }
        symbols = symbols.stream().map(symbol -> symbol.trim().toUpperCase()).filter(symbol -> !symbol.isBlank()).toList();
        restTimeout = restTimeout == null ? Duration.ofSeconds(5) : restTimeout;
        reconnectInitialDelay = reconnectInitialDelay == null ? Duration.ofSeconds(1) : reconnectInitialDelay;
        reconnectMaxDelay = reconnectMaxDelay == null ? Duration.ofSeconds(30) : reconnectMaxDelay;
        cacheTtl = cacheTtl == null ? Duration.ofSeconds(20) : cacheTtl;
        orderBookLimit = orderBookLimit <= 0 ? 100 : Math.min(orderBookLimit, 5000);
        tradeLimit = tradeLimit <= 0 ? 80 : Math.min(tradeLimit, 1000);
        candleLimit = candleLimit <= 0 ? 240 : Math.min(candleLimit, 1000);
        historicalCandleTtl = historicalCandleTtl == null || historicalCandleTtl.isNegative() || historicalCandleTtl.isZero()
            ? Duration.ofSeconds(30)
            : historicalCandleTtl;
        broadcastIntervalMs = broadcastIntervalMs <= 0 ? 50L : Math.max(16L, Math.min(broadcastIntervalMs, 1000L));
        orderBookBroadcastIntervalMs = orderBookBroadcastIntervalMs <= 0
            ? 100L
            : Math.max(50L, Math.min(orderBookBroadcastIntervalMs, 1000L));
        allTickersBroadcastIntervalMs = allTickersBroadcastIntervalMs <= 0
            ? 250L
            : Math.max(100L, Math.min(allTickersBroadcastIntervalMs, 2000L));
        orderBookBroadcastDepth = orderBookBroadcastDepth <= 0
            ? 25
            : Math.min(orderBookBroadcastDepth, orderBookLimit);
    }

    public LiveMarketDataProperties(
        boolean enabled,
        String restBaseUrl,
        String websocketBaseUrl,
        List<String> symbols,
        Duration restTimeout,
        Duration reconnectInitialDelay,
        Duration reconnectMaxDelay,
        Duration cacheTtl,
        int orderBookLimit,
        int tradeLimit,
        int candleLimit,
        Duration historicalCandleTtl
    ) {
        this(
            enabled,
            restBaseUrl,
            websocketBaseUrl,
            symbols,
            restTimeout,
            reconnectInitialDelay,
            reconnectMaxDelay,
            cacheTtl,
            orderBookLimit,
            tradeLimit,
            candleLimit,
            historicalCandleTtl,
            50L,
            100L,
            250L,
            25
        );
    }
}
