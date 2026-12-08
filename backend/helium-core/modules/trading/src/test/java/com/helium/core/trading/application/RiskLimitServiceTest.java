package com.helium.core.trading.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.helium.core.trading.domain.Market;
import com.helium.core.trading.domain.Order;
import com.helium.core.trading.domain.OrderSide;
import com.helium.core.trading.domain.OrderType;
import com.helium.core.trading.domain.TimeInForce;
import com.helium.core.trading.domain.TradingValidationException;
import com.helium.core.trading.infrastructure.OrderRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RiskLimitServiceTest {
    private final OrderRepository orderRepository = mock(OrderRepository.class);
    private final TradingAdvisoryLockService lockService = mock(TradingAdvisoryLockService.class);
    private final UUID userId = UUID.randomUUID();
    private final Market market = Market.register("BTC-USDT", "BTC", "USDT", 2, 8,
        new BigDecimal("0.0001"), new BigDecimal("1"), true, Instant.now());

    @Test
    void rejectsOrderWhenUserAlreadyHasMaxOpenOrdersInMarket() {
        RiskLimitService service = new RiskLimitService(orderRepository, lockService, 3, new BigDecimal("1000000"), "");
        when(orderRepository.countOpenOrders(userId, "BTC-USDT")).thenReturn(3L);

        assertThatThrownBy(() -> service.check(userId, market, limitBuy("0.1", "100")))
            .isInstanceOf(TradingValidationException.class)
            .hasMessageContaining("open order limit");
        verify(lockService).lock("trading:risk-limit", userId + ":BTC-USDT");
    }

    @Test
    void acceptsOrderBelowOpenOrderLimit() {
        RiskLimitService service = new RiskLimitService(orderRepository, lockService, 3, new BigDecimal("1000000"), "");
        when(orderRepository.countOpenOrders(userId, "BTC-USDT")).thenReturn(2L);

        assertThatCode(() -> service.check(userId, market, limitBuy("0.1", "100"))).doesNotThrowAnyException();
    }

    @Test
    void rejectsOrderAboveDefaultNotionalLimit() {
        RiskLimitService service = new RiskLimitService(orderRepository, lockService, 0, new BigDecimal("1000"), "");

        assertThatThrownBy(() -> service.check(userId, market, limitBuy("11", "100")))
            .isInstanceOf(TradingValidationException.class)
            .hasMessageContaining("exceeds the BTC-USDT limit of 1000");
    }

    @Test
    void perMarketOverrideReplacesDefaultNotionalLimit() {
        RiskLimitService service = new RiskLimitService(orderRepository, lockService, 0, new BigDecimal("1000"),
            "btc-usdt=5000, ETH-USDT=10");

        assertThat(service.maxOrderNotional("BTC-USDT")).isEqualByComparingTo("5000");
        assertThat(service.maxOrderNotional("ETH-USDT")).isEqualByComparingTo("10");
        assertThat(service.maxOrderNotional("SOL-USDT")).isEqualByComparingTo("1000");
        assertThatCode(() -> service.check(userId, market, limitBuy("11", "100"))).doesNotThrowAnyException();
    }

    @Test
    void zeroDisablesLimits() {
        RiskLimitService service = new RiskLimitService(orderRepository, lockService, 0, BigDecimal.ZERO, "");

        assertThatCode(() -> service.check(userId, market, limitBuy("1000000", "1000000"))).doesNotThrowAnyException();
    }

    @Test
    void rejectsMalformedOverrideConfiguration() {
        assertThatThrownBy(() -> RiskLimitService.parseOverrides("BTC-USDT"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    private Order limitBuy(String quantity, String price) {
        return Order.receive(userId, "client-" + UUID.randomUUID(), "a".repeat(64), "BTC-USDT", OrderSide.BUY,
            OrderType.LIMIT, TimeInForce.GTC, new BigDecimal(quantity), new BigDecimal(price), null,
            BigDecimal.ZERO, "USDT", "test:v1", Instant.now());
    }
}
