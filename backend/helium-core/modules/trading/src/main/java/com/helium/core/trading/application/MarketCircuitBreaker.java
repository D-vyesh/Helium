package com.helium.core.trading.application;

import com.helium.core.outbox.application.OutboxPublisher;
import com.helium.core.trading.domain.Market;
import com.helium.core.trading.infrastructure.MarketRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class MarketCircuitBreaker {
    private static final Logger log = LoggerFactory.getLogger(MarketCircuitBreaker.class);

    // Track the reference price (e.g. 5-minute VWAP) per market
    private final Map<String, BigDecimal> referencePrices = new ConcurrentHashMap<>();
    
    /** Reference-price updates below this relative move are skipped to avoid DB writes. */
    private static final BigDecimal REFERENCE_UPDATE_THRESHOLD = new BigDecimal("0.01");

    private final MarketRepository marketRepository;
    private final OutboxPublisher outboxPublisher;
    private final Clock clock;
    /** Relative deviation from the reference price that halts the market (0.10 = 10%). */
    private final BigDecimal haltThreshold;
    private final boolean enabled;

    public MarketCircuitBreaker(
        MarketRepository marketRepository,
        OutboxPublisher outboxPublisher,
        Clock clock,
        @Value("${helium.trading.circuit-breaker.halt-threshold:0.10}") BigDecimal haltThreshold,
        @Value("${helium.trading.circuit-breaker.enabled:true}") boolean enabled
    ) {
        if (haltThreshold == null || haltThreshold.signum() <= 0) {
            throw new IllegalArgumentException("helium.trading.circuit-breaker.halt-threshold must be positive");
        }
        this.marketRepository = marketRepository;
        this.outboxPublisher = outboxPublisher;
        this.clock = clock;
        this.haltThreshold = haltThreshold;
        this.enabled = enabled;
    }

    public BigDecimal haltThreshold() {
        return haltThreshold;
    }

    /**
     * Records a settled trade price. Called after settlement has committed, so it runs in its
     * own transaction. Returns true when the price breached the threshold and a halt was requested.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean recordPrice(String marketId, BigDecimal currentPrice) {
        if (!enabled || currentPrice == null || currentPrice.signum() <= 0) return false;
        Market market = marketRepository.findById(marketId).orElse(null);
        if (market == null) return false;

        BigDecimal referencePrice = referencePrices.get(marketId);
        if (referencePrice == null) {
            referencePrice = market.lastReferencePrice() != null ? market.lastReferencePrice() : currentPrice;
            referencePrices.put(marketId, referencePrice);
        }
        
        // Calculate absolute deviation
        BigDecimal deviation = currentPrice.subtract(referencePrice).abs()
                .divide(referencePrice, 4, java.math.RoundingMode.HALF_UP);

        if (deviation.compareTo(haltThreshold) > 0) {
            log.error("CIRCUIT BREAKER TRIGGERED: Market {} deviated by {}%. Halting matching engine.",
                marketId, deviation.multiply(new BigDecimal("100")));
            triggerVolatilityHalt(marketId);
            // Re-anchor at the breaching price so the market is not halted again the moment it
            // reopens at the new level.
            updateReference(market, currentPrice);
            return true;
        }
        // Update reference price smoothly if deviation > 1% to avoid excessive DB writes
        if (deviation.compareTo(REFERENCE_UPDATE_THRESHOLD) > 0) {
            updateReference(market, currentPrice);
        }
        return false;
    }

    private void updateReference(Market market, BigDecimal price) {
        referencePrices.put(market.symbol(), price);
        market.updateReferencePrice(price, clock.instant());
        marketRepository.save(market);
    }

    private void triggerVolatilityHalt(String marketId) {
        log.warn("Market {} is now HALTED. Transitioning to Auction mode.", marketId);
        outboxPublisher.publish("MARKET", marketId, "TRADING.MARKET_HALTED", "{\"marketSymbol\":\"" + marketId + "\"}");
    }
}
