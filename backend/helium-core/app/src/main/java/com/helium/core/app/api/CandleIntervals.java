package com.helium.core.app.api;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The candle intervals the public API serves, and their Binance kline codes.
 *
 * <p>Canonical codes (what clients send and what responses carry) are
 * {@code 1m 5m 15m 30m 1H 4H 1D 1W 1M}. Binance uses lower-case hour/day/week codes and
 * {@code 1M} for one month, so {@code 1m} (minute) and {@code 1M} (month) stay case-sensitive.
 * The Binance spellings {@code 1h 4h 1d 1w} are accepted as aliases.
 */
final class CandleIntervals {
    /** The interval kept live by the Binance WebSocket stream. */
    static final String STREAM_INTERVAL = "1m";

    private static final Map<String, String> TO_BINANCE;
    private static final Map<String, Duration> LENGTH;

    static {
        Map<String, String> binance = new LinkedHashMap<>();
        binance.put("1m", "1m");
        binance.put("5m", "5m");
        binance.put("15m", "15m");
        binance.put("30m", "30m");
        binance.put("1H", "1h");
        binance.put("4H", "4h");
        binance.put("1D", "1d");
        binance.put("1W", "1w");
        binance.put("1M", "1M");
        TO_BINANCE = Collections.unmodifiableMap(binance);

        Map<String, Duration> length = new LinkedHashMap<>();
        length.put("1m", Duration.ofMinutes(1));
        length.put("5m", Duration.ofMinutes(5));
        length.put("15m", Duration.ofMinutes(15));
        length.put("30m", Duration.ofMinutes(30));
        length.put("1H", Duration.ofHours(1));
        length.put("4H", Duration.ofHours(4));
        length.put("1D", Duration.ofDays(1));
        length.put("1W", Duration.ofDays(7));
        length.put("1M", Duration.ofDays(30));
        LENGTH = Collections.unmodifiableMap(length);
    }

    private CandleIntervals() {
    }

    /** Canonical code for {@code raw}; blank means the stream interval; empty when unsupported. */
    static Optional<String> canonical(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.of(STREAM_INTERVAL);
        }
        String value = raw.trim();
        if (TO_BINANCE.containsKey(value)) {
            return Optional.of(value);
        }
        return switch (value) {
            case "1h" -> Optional.of("1H");
            case "4h" -> Optional.of("4H");
            case "1d" -> Optional.of("1D");
            case "1w" -> Optional.of("1W");
            default -> Optional.empty();
        };
    }

    static String binance(String canonical) {
        String code = TO_BINANCE.get(canonical);
        if (code == null) {
            throw new IllegalArgumentException("unsupported candle interval: " + canonical);
        }
        return code;
    }

    static Duration length(String canonical) {
        return LENGTH.getOrDefault(canonical, Duration.ofMinutes(1));
    }

    static List<String> supported() {
        return List.copyOf(TO_BINANCE.keySet());
    }
}
