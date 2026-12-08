package com.helium.core.matching.application;

import java.math.BigDecimal;
import java.util.UUID;

public interface MatchingCommandPort {
    void submitOrder(SubmitOrderCommand command);
    void cancelOrder(CancelOrderCommand command);
    void expireOrder(ExpireOrderCommand command);
    
    void haltMarket(HaltMarketCommand command);
    void startAuction(StartAuctionCommand command);
    void uncrossAndResume(ResumeMarketCommand command);

    record SubmitOrderCommand(
        UUID orderId,
        String marketSymbol,
        String side,
        String orderType,
        String timeInForce,
        BigDecimal quantity,
        BigDecimal limitPrice,
        BigDecimal stopPrice,  // null for LIMIT / MARKET / POST_ONLY
        UUID ownerId           // order owner, used for self-trade prevention; may be null
    ) {
        public SubmitOrderCommand(
            UUID orderId,
            String marketSymbol,
            String side,
            String orderType,
            String timeInForce,
            BigDecimal quantity,
            BigDecimal limitPrice,
            BigDecimal stopPrice
        ) {
            this(orderId, marketSymbol, side, orderType, timeInForce, quantity, limitPrice, stopPrice, null);
        }
    }

    record CancelOrderCommand(
        UUID orderId,
        String marketSymbol
    ) {}

    record ExpireOrderCommand(
        UUID orderId,
        String marketSymbol
    ) {}

    /**
     * @param manual true when an administrator halts the market: the circuit-breaker scheduler
     *               will not auto-resume it; only {@link #uncrossAndResume} lifts it.
     */
    record HaltMarketCommand(
        String marketSymbol,
        boolean manual
    ) {
        public HaltMarketCommand(String marketSymbol) {
            this(marketSymbol, false);
        }
    }

    record StartAuctionCommand(
        String marketSymbol
    ) {}

    record ResumeMarketCommand(
        String marketSymbol
    ) {}
}
