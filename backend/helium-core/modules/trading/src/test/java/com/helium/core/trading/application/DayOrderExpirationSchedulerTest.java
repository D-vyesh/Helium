package com.helium.core.trading.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.helium.core.matching.application.ConfiguredTrustedTradingActorIssuer;
import com.helium.core.matching.application.MatchingCommandPort;
import com.helium.core.trading.domain.Market;
import com.helium.core.trading.infrastructure.MarketRepository;
import com.helium.core.trading.infrastructure.OrderRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

class DayOrderExpirationSchedulerTest {
    private final MarketRepository marketRepository = mock(MarketRepository.class);
    private final OrderRepository orderRepository = mock(OrderRepository.class);
    private final MatchingCommandPort matchingCommandPort = mock(MatchingCommandPort.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    @Test
    void lastCloseIsTodayOnceClosePassedOtherwiseYesterday() {
        LocalTime close = LocalTime.of(23, 59, 59);
        assertThat(DayOrderExpirationScheduler.lastCloseBefore(Instant.parse("2026-03-10T12:00:00Z"), close))
            .isEqualTo(Instant.parse("2026-03-09T23:59:59Z"));
        assertThat(DayOrderExpirationScheduler.lastCloseBefore(Instant.parse("2026-03-10T23:59:59Z"), close))
            .isEqualTo(Instant.parse("2026-03-10T23:59:59Z"));
        assertThat(DayOrderExpirationScheduler.lastCloseBefore(Instant.parse("2026-03-11T00:00:30Z"), close))
            .isEqualTo(Instant.parse("2026-03-10T23:59:59Z"));
    }

    @Test
    void catchesUpOnClosesMissedWhileDownAndExpiresEachOrderInItsOwnTransaction() {
        // The app was down over the 2026-03-09 close and starts again at 10:15 on the 10th.
        Instant now = Instant.parse("2026-03-10T10:15:00Z");
        Market market = Market.register("BTC-USDT", "BTC", "USDT", 2, 8, new BigDecimal("0.0001"), BigDecimal.ONE, true, now);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(marketRepository.findByEnabledTrueOrderBySymbolAsc()).thenReturn(List.of(market));
        when(orderRepository.findOpenDayOrderIdsCreatedBefore("BTC-USDT", Instant.parse("2026-03-09T23:59:59Z")))
            .thenReturn(List.of(first, second));
        doThrow(new IllegalStateException("boom")).when(matchingCommandPort)
            .expireOrder(new MatchingCommandPort.ExpireOrderCommand(first, "BTC-USDT"));

        int expired = scheduler(now).expireDueDayOrders();

        assertThat(expired).isEqualTo(1);
        verify(matchingCommandPort).expireOrder(new MatchingCommandPort.ExpireOrderCommand(second, "BTC-USDT"));
        // one REQUIRES_NEW transaction per order, plus the read-only lookups
        verify(transactionManager, times(2)).getTransaction(org.mockito.ArgumentMatchers.argThat(
            (TransactionDefinition definition) -> definition != null
                && definition.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW));
    }

    @Test
    void ordersPlacedAfterTheLastCloseAreLeftAlone() {
        Instant now = Instant.parse("2026-03-10T10:15:00Z");
        Market market = Market.register("BTC-USDT", "BTC", "USDT", 2, 8, new BigDecimal("0.0001"), BigDecimal.ONE, true, now);
        when(marketRepository.findByEnabledTrueOrderBySymbolAsc()).thenReturn(List.of(market));
        when(orderRepository.findOpenDayOrderIdsCreatedBefore(eq("BTC-USDT"), any())).thenReturn(List.of());

        assertThat(scheduler(now).expireDueDayOrders()).isZero();
        verify(matchingCommandPort, times(0)).expireOrder(any());
    }

    @SuppressWarnings("unchecked")
    private DayOrderExpirationScheduler scheduler(Instant now) {
        ObjectProvider<MatchingCommandPort> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(matchingCommandPort);
        return new DayOrderExpirationScheduler(
            marketRepository,
            orderRepository,
            provider,
            new ConfiguredTrustedTradingActorIssuer("perm"),
            "perm",
            transactionManager,
            Clock.fixed(now, ZoneOffset.UTC)
        );
    }
}
