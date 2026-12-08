package com.helium.core.trading.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.helium.core.outbox.application.OutboxPublisher;
import com.helium.core.trading.domain.Market;
import com.helium.core.trading.infrastructure.MarketRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MarketCircuitBreakerTest {
    private final MarketRepository marketRepository = mock(MarketRepository.class);
    private final OutboxPublisher outboxPublisher = mock(OutboxPublisher.class);
    private final Market market = Market.register("BTC-USDT", "BTC", "USDT", 2, 8,
        new BigDecimal("0.0001"), new BigDecimal("1"), true, Instant.now());

    @Test
    void halts_whenPriceMovesMoreThanConfiguredThreshold() {
        when(marketRepository.findById("BTC-USDT")).thenReturn(Optional.of(market));
        MarketCircuitBreaker breaker = breaker("0.10");

        assertThat(breaker.recordPrice("BTC-USDT", new BigDecimal("100"))).isFalse();
        assertThat(breaker.recordPrice("BTC-USDT", new BigDecimal("111"))).isTrue();

        verify(outboxPublisher).publish(eq("MARKET"), eq("BTC-USDT"), eq("TRADING.MARKET_HALTED"), anyString());
        // Re-anchored at the breaching price, so trading at the new level does not halt again.
        assertThat(market.lastReferencePrice()).isEqualByComparingTo("111");
        assertThat(breaker.recordPrice("BTC-USDT", new BigDecimal("112"))).isFalse();
    }

    @Test
    void thresholdIsConfigurable() {
        when(marketRepository.findById("BTC-USDT")).thenReturn(Optional.of(market));
        MarketCircuitBreaker breaker = breaker("0.25");

        breaker.recordPrice("BTC-USDT", new BigDecimal("100"));
        assertThat(breaker.recordPrice("BTC-USDT", new BigDecimal("120"))).isFalse();

        verify(outboxPublisher, never()).publish(anyString(), anyString(), anyString(), anyString());
        assertThat(breaker.haltThreshold()).isEqualByComparingTo("0.25");
    }

    @Test
    void disabledBreakerNeverHalts() {
        MarketCircuitBreaker breaker = new MarketCircuitBreaker(marketRepository, outboxPublisher, Clock.systemUTC(),
            new BigDecimal("0.10"), false);

        assertThat(breaker.recordPrice("BTC-USDT", new BigDecimal("100"))).isFalse();
        verify(marketRepository, never()).findById(anyString());
    }

    @Test
    void rejectsNonPositiveThreshold() {
        assertThatThrownBy(() -> breaker("0")).isInstanceOf(IllegalArgumentException.class);
    }

    private MarketCircuitBreaker breaker(String threshold) {
        return new MarketCircuitBreaker(marketRepository, outboxPublisher, Clock.systemUTC(), new BigDecimal(threshold), true);
    }
}
