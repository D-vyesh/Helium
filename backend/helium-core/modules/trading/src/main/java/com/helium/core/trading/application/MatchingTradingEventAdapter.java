package com.helium.core.trading.application;

import com.helium.core.matching.application.MatchingEventPort;
import com.helium.core.matching.application.MatchingExecutionLookupPort;
import com.helium.core.matching.application.TrustedMatchingActorIssuer;
import com.helium.core.trading.domain.Market;
import com.helium.core.trading.domain.Order;
import com.helium.core.trading.domain.TradingValidationException;
import com.helium.core.trading.infrastructure.MarketRepository;
import com.helium.core.trading.infrastructure.OrderRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
class MatchingTradingEventAdapter implements MatchingEventPort {
    private static final Logger log = LoggerFactory.getLogger(MatchingTradingEventAdapter.class);
    private final TrustedMatchingActorIssuer matchingActorIssuer;
    private final String matchingPermission;
    private final OrderStatusService orderStatusService;
    private final OrderExpirationService orderExpirationService;
    private final TradingSettlementPort tradingSettlementPort;
    private final MatchingExecutionLookupPort matchingExecutionLookupPort;
    private final OrderRepository orderRepository;
    private final MarketRepository marketRepository;
    private final RiskSurveillanceEngine riskSurveillanceEngine;
    private final MarketCircuitBreaker marketCircuitBreaker;

    MatchingTradingEventAdapter(
        TrustedMatchingActorIssuer matchingActorIssuer,
        @Value("${helium.matching.actor-permission:local-dev-matching-permission}") String matchingPermission,
        OrderStatusService orderStatusService,
        OrderExpirationService orderExpirationService,
        TradingSettlementPort tradingSettlementPort,
        MatchingExecutionLookupPort matchingExecutionLookupPort,
        OrderRepository orderRepository,
        MarketRepository marketRepository,
        RiskSurveillanceEngine riskSurveillanceEngine,
        MarketCircuitBreaker marketCircuitBreaker
    ) {
        this.matchingActorIssuer = matchingActorIssuer;
        this.matchingPermission = matchingPermission;
        this.orderStatusService = orderStatusService;
        this.orderExpirationService = orderExpirationService;
        this.tradingSettlementPort = tradingSettlementPort;
        this.matchingExecutionLookupPort = matchingExecutionLookupPort;
        this.orderRepository = orderRepository;
        this.marketRepository = marketRepository;
        this.riskSurveillanceEngine = riskSurveillanceEngine;
        this.marketCircuitBreaker = marketCircuitBreaker;
    }

    @Override
    public void orderAccepted(OrderAcceptedEvent event) {
        withMatchingActor(() -> orderStatusService.markAccepted(event.orderId(), event.orderOffset()));
    }

    @Override
    public void orderCancelled(OrderCancelledEvent event) {
        withMatchingActor(() -> orderStatusService.markCancelled(event.orderId(), event.orderOffset()));

        if (event.engineInitiated()) {
            // IOC/FOK/MARKET remainders and self-trade prevention are not user cancellations.
            riskSurveillanceEngine.forgetOrder(event.orderId());
            return;
        }
        try {
            orderRepository.findById(event.orderId()).ifPresent(order ->
                riskSurveillanceEngine.analyzeCancellationForSpoofing(order.id(), order.userId(), order.marketSymbol()));
        } catch (RuntimeException exception) {
            log.error("Spoofing analysis failed for order {}", event.orderId(), exception);
        }
    }

    @Override
    public void orderExpired(OrderExpiredEvent event) {
        withMatchingActor(() -> orderExpirationService.expireOrder(event.orderId(), event.orderOffset()));
    }

    @Override
    public void orderRejected(OrderRejectedEvent event) {
        withMatchingActor(() -> orderStatusService.markRejected(event.orderId(), event.reason(), event.orderOffset()));
    }

    @Override
    public void executionCreated(ExecutionCreatedEvent event) {
        verifyPersistedExecution(event);
        Order buyer = orderRepository.findById(event.buyerOrderId())
            .orElseThrow(() -> new TradingValidationException("buyer order not found"));
        Order seller = orderRepository.findById(event.sellerOrderId())
            .orElseThrow(() -> new TradingValidationException("seller order not found"));
            
        riskSurveillanceEngine.analyzeExecutionForWashTrading(
            buyer.userId(), seller.userId(), event.marketSymbol(), event.executionId().toString(),
            event.buyerOrderId(), event.sellerOrderId()
        );

        Market market = marketRepository.findById(event.marketSymbol())
            .orElseThrow(() -> new TradingValidationException("market not found"));
        BigDecimal buyerFee = feeFor(buyer, event.quantity(), event.price(), market);
        BigDecimal sellerFee = feeFor(seller, event.quantity(), event.price(), market);
        withMatchingActor(() -> tradingSettlementPort.processExecution(new TradingSettlementPort.TradeExecutionCommand(
            event.executionId(),
            event.sequence(),
            event.buyerOrderOffset(),
            event.sellerOrderOffset(),
            event.buyerOrderId(),
            event.sellerOrderId(),
            event.marketSymbol(),
            event.quantity(),
            event.price(),
            buyerFee,
            sellerFee
        )));

        // Feed the settled trade price to the volatility circuit breaker. It runs in its own
        // transaction and must never undo or fail an execution that has already settled.
        try {
            marketCircuitBreaker.recordPrice(event.marketSymbol(), event.price());
        } catch (RuntimeException exception) {
            log.error("Circuit breaker failed to record price for market {}", event.marketSymbol(), exception);
        }
    }

    private void verifyPersistedExecution(ExecutionCreatedEvent event) {
        var execution = matchingExecutionLookupPort.findByExecutionId(event.executionId())
            .orElseThrow(() -> new TradingValidationException("matching execution not found"));
        if (!execution.marketSymbol().equals(event.marketSymbol())
            || !execution.buyerOrderId().equals(event.buyerOrderId())
            || !execution.sellerOrderId().equals(event.sellerOrderId())
            || !execution.makerOrderId().equals(event.makerOrderId())
            || !execution.takerOrderId().equals(event.takerOrderId())
            || execution.quantity().compareTo(event.quantity()) != 0
            || execution.price().compareTo(event.price()) != 0
            || execution.sequence() != event.sequence()
            || execution.buyerOrderOffset() != event.buyerOrderOffset()
            || execution.sellerOrderOffset() != event.sellerOrderOffset()) {
            throw new TradingValidationException("matching execution event does not match persisted execution");
        }
    }

    private BigDecimal feeFor(Order order, BigDecimal quantity, BigDecimal price, Market market) {
        if (order.feeAssetCode().equals(market.baseAsset())) {
            return quantity.multiply(order.feeRate()).setScale(18, RoundingMode.HALF_UP).stripTrailingZeros();
        }
        if (order.feeAssetCode().equals(market.quoteAsset())) {
            return quantity.multiply(price).multiply(order.feeRate()).setScale(18, RoundingMode.HALF_UP).stripTrailingZeros();
        }
        throw new TradingValidationException("order fee asset does not belong to market");
    }

    private void withMatchingActor(Runnable operation) {
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        try {
            SecurityContextHolder.getContext().setAuthentication(matchingActorIssuer.issueMatchingActor(matchingPermission));
            operation.run();
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
        }
    }
}
