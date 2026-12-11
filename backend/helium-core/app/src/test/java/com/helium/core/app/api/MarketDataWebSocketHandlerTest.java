package com.helium.core.app.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.app.api.MarketDataWebSocketHandler.SnapshotEvent;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

class MarketDataWebSocketHandlerTest {
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final MarketDataWebSocketHandler handler = new MarketDataWebSocketHandler(objectMapper);

    @AfterEach
    void tearDown() {
        handler.shutdown();
    }

    @Test
    void multiplexSessionSubscribesReceivesSnapshotAndUnsubscribesCleanly() throws Exception {
        List<String> sent = new CopyOnWriteArrayList<>();
        CountDownLatch delivered = new CountDownLatch(3);
        WebSocketSession session = mockSession("mux-1", "/ws/markets/stream", sent, delivered);

        handler.setSnapshotProvider(topic -> "BTCUSDT/TICKER".equals(topic)
            ? Optional.of(new SnapshotEvent("ticker", Map.of("market", "BTCUSDT", "lastPrice", 64000)))
            : Optional.empty());

        handler.afterConnectionEstablished(session);
        handler.handleTextMessage(session, new TextMessage("{\"op\":\"subscribe\",\"topics\":[\"BTCUSDT/TICKER\",\"ALL/TICKERS\"]}"));

        assertThat(handler.hasSubscribers("BTCUSDT/TICKER")).isTrue();
        assertThat(handler.hasSubscribers("ALL/TICKERS")).isTrue();

        handler.broadcast("BTCUSDT/TICKER", "ticker", Map.of("market", "BTCUSDT", "lastPrice", 64125));
        assertThat(delivered.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(sent).anyMatch(msg -> msg.contains("\"type\":\"connected\""));
        assertThat(sent).anyMatch(msg -> msg.contains("\"lastPrice\":64000"));
        assertThat(sent).anyMatch(msg -> msg.contains("\"lastPrice\":64125"));

        handler.handleTextMessage(session, new TextMessage("{\"op\":\"unsubscribe\",\"topics\":[\"BTCUSDT/TICKER\"]}"));
        assertThat(handler.hasSubscribers("BTCUSDT/TICKER")).isFalse();
        assertThat(handler.hasSubscribers("ALL/TICKERS")).isTrue();

        handler.afterConnectionClosed(session, CloseStatus.NORMAL);
        assertThat(handler.hasSubscribers("ALL/TICKERS")).isFalse();
    }

    @Test
    void legacySingleTopicRouteRemainsSupported() throws Exception {
        List<String> sent = new CopyOnWriteArrayList<>();
        CountDownLatch delivered = new CountDownLatch(2);
        WebSocketSession session = mockSession("legacy-1", "/ws/markets/ethusdt/ticker", sent, delivered);

        handler.afterConnectionEstablished(session);
        assertThat(handler.hasSubscribers("ETHUSDT/TICKER")).isTrue();

        handler.broadcast("ETHUSDT/TICKER", "ticker", Map.of("market", "ETHUSDT", "lastPrice", 3200));
        assertThat(delivered.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(sent).anyMatch(msg -> msg.contains("\"topic\":\"ETHUSDT/TICKER\"") && msg.contains("3200"));
    }

    private static WebSocketSession mockSession(String id, String path, List<String> sent, CountDownLatch latch) throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.getUri()).thenReturn(URI.create("ws://localhost:8080" + path));
        when(session.isOpen()).thenReturn(true);
        doAnswer(invocation -> {
            TextMessage message = invocation.getArgument(0);
            sent.add(message.getPayload());
            latch.countDown();
            return null;
        }).when(session).sendMessage(any(TextMessage.class));
        return session;
    }
}
