package com.helium.core.matching.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.matching.application.MatchingCommandPort;
import com.helium.core.matching.application.TrustedTradingActorIssuer;
import com.helium.core.outbox.application.OutboxEventHandler;
import com.helium.core.outbox.application.OutboxMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class MarketHaltOutboxEventHandler implements OutboxEventHandler {
    private static final Logger log = LoggerFactory.getLogger(MarketHaltOutboxEventHandler.class);

    private final ObjectMapper objectMapper;
    private final MatchingCommandPort matchingCommandPort;
    private final TrustedTradingActorIssuer tradingActorIssuer;
    private final String tradingPermission;

    public MarketHaltOutboxEventHandler(
        ObjectMapper objectMapper,
        MatchingCommandPort matchingCommandPort,
        TrustedTradingActorIssuer tradingActorIssuer,
        @Value("${helium.trading.actor-permission:local-dev-trading-permission}") String tradingPermission
    ) {
        this.objectMapper = objectMapper;
        this.matchingCommandPort = matchingCommandPort;
        this.tradingActorIssuer = tradingActorIssuer;
        this.tradingPermission = tradingPermission;
    }

    @Override
    public boolean supports(String eventType) {
        return "TRADING.MARKET_HALTED".equals(eventType);
    }

    @Override
    public void handle(OutboxMessage message) {
        try {
            JsonNode payload = objectMapper.readTree(message.payload());
            String marketSymbol = payload.path("marketSymbol").asText();
            
            if (marketSymbol == null || marketSymbol.isEmpty()) {
                log.error("Missing marketSymbol in TRADING.MARKET_HALTED payload");
                return;
            }

            log.info("Received MARKET_HALTED event for market {}. Halting matching engine.", marketSymbol);
            // The outbox processor runs without a security context; MatchingEngineService only
            // accepts market-state commands from the trusted trading system actor.
            Authentication previous = SecurityContextHolder.getContext().getAuthentication();
            try {
                SecurityContextHolder.getContext().setAuthentication(tradingActorIssuer.issueTradingActor(tradingPermission));
                matchingCommandPort.haltMarket(new MatchingCommandPort.HaltMarketCommand(marketSymbol));
            } finally {
                SecurityContextHolder.getContext().setAuthentication(previous);
            }
        } catch (Exception exception) {
            throw new RuntimeException("Failed to process TRADING.MARKET_HALTED outbox event " + message.id(), exception);
        }
    }
}
