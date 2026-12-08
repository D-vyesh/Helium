package com.helium.core.trading.application;

import com.helium.core.trading.domain.Market;
import com.helium.core.trading.domain.Order;
import com.helium.core.trading.domain.TradingValidationException;
import com.helium.core.trading.infrastructure.OrderRepository;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Pre-trade risk limits checked when an order is placed, before any funds are reserved.
 *
 * <ul>
 *   <li><b>Max open orders</b> per user per market
 *       ({@code helium.trading.risk-limits.max-open-orders-per-market},
 *       env {@code HELIUM_RISK_MAX_OPEN_ORDERS_PER_MARKET}). 0 disables the check.</li>
 *   <li><b>Max order notional</b> (quantity × price, in the quote asset) per market. The default
 *       ({@code helium.trading.risk-limits.max-order-notional}, env
 *       {@code HELIUM_RISK_MAX_ORDER_NOTIONAL}) applies to every market unless overridden in
 *       {@code helium.trading.risk-limits.market-max-order-notional}, env
 *       {@code HELIUM_RISK_MARKET_MAX_ORDER_NOTIONAL}, formatted
 *       {@code BTC-USDT=250000,ETH-USDT=100000}. 0 disables the check.</li>
 * </ul>
 *
 * <p>The notional uses the order's limit price (the protection price for a MARKET buy). A MARKET
 * sell without a price is valued at the market's last reference price; when there is none the
 * notional check is skipped for that order.
 */
@Service
public class RiskLimitService {
    private final OrderRepository orderRepository;
    private final TradingAdvisoryLockService lockService;
    private final int maxOpenOrdersPerMarket;
    private final BigDecimal defaultMaxOrderNotional;
    private final Map<String, BigDecimal> marketMaxOrderNotional;

    public RiskLimitService(
        OrderRepository orderRepository,
        TradingAdvisoryLockService lockService,
        @Value("${helium.trading.risk-limits.max-open-orders-per-market:200}") int maxOpenOrdersPerMarket,
        @Value("${helium.trading.risk-limits.max-order-notional:1000000}") BigDecimal defaultMaxOrderNotional,
        @Value("${helium.trading.risk-limits.market-max-order-notional:}") String marketMaxOrderNotional
    ) {
        if (maxOpenOrdersPerMarket < 0) {
            throw new IllegalArgumentException("helium.trading.risk-limits.max-open-orders-per-market must not be negative");
        }
        if (defaultMaxOrderNotional == null || defaultMaxOrderNotional.signum() < 0) {
            throw new IllegalArgumentException("helium.trading.risk-limits.max-order-notional must not be negative");
        }
        this.orderRepository = orderRepository;
        this.lockService = lockService;
        this.maxOpenOrdersPerMarket = maxOpenOrdersPerMarket;
        this.defaultMaxOrderNotional = defaultMaxOrderNotional;
        this.marketMaxOrderNotional = parseOverrides(marketMaxOrderNotional);
    }

    /**
     * Rejects the order with a {@link TradingValidationException} when it breaches a limit. Must
     * run inside the placement transaction: it takes a per-user, per-market advisory lock so two
     * concurrent placements cannot both pass the open-order count.
     */
    public void check(UUID userId, Market market, Order order) {
        checkNotional(market, order);
        if (maxOpenOrdersPerMarket > 0) {
            lockService.lock("trading:risk-limit", userId + ":" + market.symbol());
            long open = orderRepository.countOpenOrders(userId, market.symbol());
            if (open >= maxOpenOrdersPerMarket) {
                throw new TradingValidationException(
                    "open order limit reached for " + market.symbol() + " (max " + maxOpenOrdersPerMarket + ")");
            }
        }
    }

    public int maxOpenOrdersPerMarket() {
        return maxOpenOrdersPerMarket;
    }

    public BigDecimal maxOrderNotional(String marketSymbol) {
        return marketMaxOrderNotional.getOrDefault(normalize(marketSymbol), defaultMaxOrderNotional);
    }

    private void checkNotional(Market market, Order order) {
        BigDecimal limit = maxOrderNotional(market.symbol());
        if (limit.signum() == 0) {
            return;
        }
        BigDecimal price = order.limitPrice() != null ? order.limitPrice() : market.lastReferencePrice();
        if (price == null) {
            return;
        }
        BigDecimal notional = order.quantity().multiply(price);
        if (notional.compareTo(limit) > 0) {
            throw new TradingValidationException(
                "order notional " + notional.stripTrailingZeros().toPlainString() + " exceeds the "
                    + market.symbol() + " limit of " + limit.stripTrailingZeros().toPlainString());
        }
    }

    static Map<String, BigDecimal> parseOverrides(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        Map<String, BigDecimal> overrides = new LinkedHashMap<>();
        for (String entry : raw.split(",")) {
            if (entry.isBlank()) {
                continue;
            }
            String[] parts = entry.split("=", 2);
            if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
                throw new IllegalArgumentException("invalid market notional limit entry '" + entry.trim()
                    + "', expected SYMBOL=AMOUNT");
            }
            BigDecimal amount = new BigDecimal(parts[1].trim());
            if (amount.signum() < 0) {
                throw new IllegalArgumentException("market notional limit must not be negative: " + entry.trim());
            }
            overrides.put(normalize(parts[0]), amount);
        }
        return Collections.unmodifiableMap(overrides);
    }

    private static String normalize(String symbol) {
        return symbol.trim().toUpperCase(Locale.ROOT);
    }
}
