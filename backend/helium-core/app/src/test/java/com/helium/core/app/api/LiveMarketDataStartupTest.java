package com.helium.core.app.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class LiveMarketDataStartupTest {
    private HttpServer slowBinanceStub;

    @AfterEach
    void tearDown() {
        if (slowBinanceStub != null) {
            slowBinanceStub.stop(0);
        }
    }

    @Test
    void startDoesNotBlockStartupWhenUpstreamRestIsSlowAndSeedsMarketsImmediately() throws Exception {
        CountDownLatch releaseServer = new CountDownLatch(1);
        slowBinanceStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slowBinanceStub.createContext("/api/v3/", exchange -> {
            try {
                releaseServer.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            byte[] empty = "{}".getBytes();
            exchange.sendResponseHeaders(200, empty.length);
            exchange.getResponseBody().write(empty);
            exchange.close();
        });
        slowBinanceStub.start();

        String baseUrl = "http://127.0.0.1:" + slowBinanceStub.getAddress().getPort();
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        LiveMarketDataCache cache = new LiveMarketDataCache(
            mock(RedisInfrastructureService.class), mapper, new SimpleMeterRegistry());
        LiveMarketDataService service = new LiveMarketDataService(
            new LiveMarketDataProperties(
                true,
                baseUrl,
                "ws://127.0.0.1:" + slowBinanceStub.getAddress().getPort(),
                List.of("BTCUSDT", "ETHUSDT", "SOLUSDT"),
                Duration.ofSeconds(2),
                Duration.ofSeconds(1),
                Duration.ofSeconds(5),
                Duration.ofSeconds(20),
                100,
                80,
                240,
                Duration.ofMinutes(5)
            ),
            cache,
            mock(MarketDataWebSocketHandler.class),
            mapper,
            RestClient.builder(),
            new SimpleMeterRegistry()
        );

        long startNanos = System.nanoTime();
        service.start();
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        releaseServer.countDown();
        service.stop();

        assertThat(elapsedMillis).isLessThan(1000L);
        assertThat(service.markets()).extracting(LiveMarketDataModels.MarketView::symbol)
            .containsExactly("BTCUSDT", "ETHUSDT", "SOLUSDT");
    }
}
