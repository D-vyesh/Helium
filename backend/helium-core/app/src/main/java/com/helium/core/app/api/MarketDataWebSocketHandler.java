package com.helium.core.app.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
public class MarketDataWebSocketHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(MarketDataWebSocketHandler.class);
    private static final String MULTIPLEX_PATH = "/ws/markets/stream";
    private static final int MAX_OUTBOUND_QUEUE = 64;
    private static final int MAX_TOPICS_PER_SESSION = 64;

    private final Map<String, Set<WebSocketSession>> sessionsByTopic = new ConcurrentHashMap<>();
    private final Map<WebSocketSession, Set<String>> topicsBySession = new ConcurrentHashMap<>();
    private final Map<WebSocketSession, SessionWriter> writers = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper;
    private final ExecutorService sendExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private volatile Function<String, Optional<SnapshotEvent>> snapshotProvider;

    public MarketDataWebSocketHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void setSnapshotProvider(Function<String, Optional<SnapshotEvent>> snapshotProvider) {
        this.snapshotProvider = snapshotProvider;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        writers.put(session, new SessionWriter(session));
        topicsBySession.put(session, ConcurrentHashMap.newKeySet());

        if (isMultiplexSession(session)) {
            enqueueEvent(session, new SocketEvent("connected", "STREAM", Instant.now(), null));
            return;
        }

        String topic = topic(session);
        subscribe(session, topic);
        enqueueEvent(session, new SocketEvent("connected", topic, Instant.now(), null));
        sendInitialSnapshot(session, topic);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        String payload = message.getPayload();
        if (payload == null || payload.isBlank()) {
            return;
        }
        try {
            JsonNode root = objectMapper.readTree(payload);
            String op = root.path("op").asText("").trim().toLowerCase(Locale.ROOT);
            switch (op) {
                case "subscribe" -> handleSubscribe(session, root.path("topics"));
                case "unsubscribe" -> handleUnsubscribe(session, root.path("topics"));
                case "ping" -> enqueueEvent(session, new SocketEvent("pong", "STREAM", Instant.now(), null));
                default -> {
                    // Ignore unknown control frames.
                }
            }
        } catch (Exception exception) {
            log.debug("Ignoring malformed market-data WebSocket frame from session={}", session.getId(), exception);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        cleanupSession(session);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        cleanupSession(session);
    }

    public boolean hasSubscribers(String topic) {
        Set<WebSocketSession> sessions = sessionsByTopic.get(normalizeTopic(topic));
        return sessions != null && !sessions.isEmpty();
    }

    public void broadcast(String topic, String eventType, Object payload) {
        String normalized = normalizeTopic(topic);
        Set<WebSocketSession> sessions = sessionsByTopic.get(normalized);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        String body = serializeEvent(new SocketEvent(eventType, normalized, Instant.now(), payload));
        for (WebSocketSession session : sessions) {
            SessionWriter writer = writers.get(session);
            if (writer != null) {
                writer.enqueue(body);
            } else {
                sendInline(session, body);
            }
        }
    }

    @Scheduled(fixedRate = 15000)
    public void heartbeat() {
        if (writers.isEmpty()) {
            return;
        }
        String body = serializeEvent(new SocketEvent("heartbeat", "STREAM", Instant.now(), null));
        writers.forEach((session, writer) -> {
            if (session.isOpen()) {
                writer.enqueue(body);
            } else {
                cleanupSession(session);
            }
        });
    }

    @PreDestroy
    public void shutdown() {
        sendExecutor.shutdownNow();
    }

    private void handleSubscribe(WebSocketSession session, JsonNode topicsNode) {
        if (topicsNode == null || !topicsNode.isArray()) {
            return;
        }
        Set<String> currentTopics = topicsBySession.computeIfAbsent(session, ignored -> ConcurrentHashMap.newKeySet());
        for (JsonNode topicNode : topicsNode) {
            if (currentTopics.size() >= MAX_TOPICS_PER_SESSION) {
                break;
            }
            String normalized = normalizeTopic(topicNode.asText(""));
            if (normalized.isBlank()) {
                continue;
            }
            if (subscribe(session, normalized)) {
                sendInitialSnapshot(session, normalized);
            }
        }
    }

    private void handleUnsubscribe(WebSocketSession session, JsonNode topicsNode) {
        if (topicsNode == null || !topicsNode.isArray()) {
            return;
        }
        Set<String> currentTopics = topicsBySession.get(session);
        if (currentTopics == null) {
            return;
        }
        for (JsonNode topicNode : topicsNode) {
            String normalized = normalizeTopic(topicNode.asText(""));
            if (currentTopics.remove(normalized)) {
                Set<WebSocketSession> topicSessions = sessionsByTopic.get(normalized);
                if (topicSessions != null) {
                    topicSessions.remove(session);
                }
            }
        }
    }

    private boolean subscribe(WebSocketSession session, String normalizedTopic) {
        Set<String> sessionTopics = topicsBySession.computeIfAbsent(session, ignored -> ConcurrentHashMap.newKeySet());
        if (!sessionTopics.add(normalizedTopic)) {
            return false;
        }
        sessionsByTopic.computeIfAbsent(normalizedTopic, ignored -> ConcurrentHashMap.newKeySet()).add(session);
        return true;
    }

    private void sendInitialSnapshot(WebSocketSession session, String normalizedTopic) {
        Function<String, Optional<SnapshotEvent>> provider = snapshotProvider;
        if (provider == null) {
            return;
        }
        try {
            provider.apply(normalizedTopic).ifPresent(snapshot ->
                enqueueEvent(session, new SocketEvent(snapshot.eventType(), normalizedTopic, Instant.now(), snapshot.payload()))
            );
        } catch (Exception exception) {
            log.debug("Unable to push initial snapshot for topic={}", normalizedTopic, exception);
        }
    }

    private void cleanupSession(WebSocketSession session) {
        Set<String> subscribed = topicsBySession.remove(session);
        if (subscribed != null) {
            for (String subscribedTopic : subscribed) {
                Set<WebSocketSession> topicSessions = sessionsByTopic.get(subscribedTopic);
                if (topicSessions != null) {
                    topicSessions.remove(session);
                }
            }
        } else {
            sessionsByTopic.values().forEach(sessions -> sessions.remove(session));
        }
        SessionWriter writer = writers.remove(session);
        if (writer != null) {
            writer.close();
        }
    }

    private void enqueueEvent(WebSocketSession session, SocketEvent event) {
        String body = serializeEvent(event);
        SessionWriter writer = writers.get(session);
        if (writer != null) {
            writer.enqueue(body);
        } else {
            sendInline(session, body);
        }
    }

    private String serializeEvent(SocketEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (IOException exception) {
            throw new IllegalStateException("websocket payload serialization failed", exception);
        }
    }

    private void sendInline(WebSocketSession session, String body) {
        try {
            if (session.isOpen()) {
                synchronized (session) {
                    if (session.isOpen()) {
                        session.sendMessage(new TextMessage(body));
                    }
                }
            }
        } catch (IOException ignored) {
            closeQuietly(session);
        }
    }

    private void closeQuietly(WebSocketSession session) {
        cleanupSession(session);
        try {
            if (session.isOpen()) {
                session.close(CloseStatus.SERVER_ERROR);
            }
        } catch (IOException closeIgnored) {
            // session is already gone
        }
    }

    private boolean isMultiplexSession(WebSocketSession session) {
        URI uri = session.getUri();
        return uri != null && MULTIPLEX_PATH.equalsIgnoreCase(uri.getPath());
    }

    private String topic(WebSocketSession session) {
        URI uri = session.getUri();
        if (uri == null) {
            return "UNKNOWN";
        }
        return normalizeTopic(uri.getPath().replace("/ws/markets/", ""));
    }

    private static String normalizeTopic(String topic) {
        if (topic == null) {
            return "";
        }
        return topic.trim().toUpperCase(Locale.ROOT);
    }

    public record SnapshotEvent(String eventType, Object payload) {}

    private record SocketEvent(String type, String topic, Instant time, Object payload) {}

    /**
     * Per-session non-blocking outbound queue. Isolates slow consumers from the
     * market-data broadcaster by dropping oldest queued frames on backpressure
     * and draining sequentially on a virtual thread.
     */
    private final class SessionWriter {
        private final WebSocketSession session;
        private final Deque<String> queue = new ArrayDeque<>(MAX_OUTBOUND_QUEUE);
        private final AtomicBoolean draining = new AtomicBoolean(false);
        private volatile boolean closed;

        private SessionWriter(WebSocketSession session) {
            this.session = session;
        }

        private void enqueue(String body) {
            if (closed || !session.isOpen()) {
                return;
            }
            synchronized (queue) {
                if (closed) {
                    return;
                }
                if (queue.size() >= MAX_OUTBOUND_QUEUE) {
                    queue.pollFirst();
                }
                queue.addLast(body);
            }
            scheduleDrain();
        }

        private void close() {
            closed = true;
            synchronized (queue) {
                queue.clear();
            }
        }

        private void scheduleDrain() {
            if (closed || !draining.compareAndSet(false, true)) {
                return;
            }
            try {
                sendExecutor.execute(this::drain);
            } catch (RuntimeException rejected) {
                draining.set(false);
            }
        }

        private void drain() {
            try {
                while (!closed && session.isOpen()) {
                    String next;
                    synchronized (queue) {
                        next = queue.pollFirst();
                    }
                    if (next == null) {
                        break;
                    }
                    try {
                        session.sendMessage(new TextMessage(next));
                    } catch (IOException | IllegalStateException ignored) {
                        closeQuietly(session);
                        return;
                    }
                }
            } finally {
                draining.set(false);
                boolean hasMore;
                synchronized (queue) {
                    hasMore = !closed && !queue.isEmpty();
                }
                if (hasMore && session.isOpen()) {
                    scheduleDrain();
                }
            }
        }
    }
}
