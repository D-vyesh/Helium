package com.helium.core.matching.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.matching.application.ConfiguredTrustedTradingActorIssuer;
import com.helium.core.matching.application.MatchingCommandPort;
import com.helium.core.matching.application.TrustedTradingAuthentication;
import com.helium.core.outbox.application.OutboxMessage;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

class MarketHaltOutboxEventHandlerTest {
    private final MatchingCommandPort matchingCommandPort = mock(MatchingCommandPort.class);
    private final MarketHaltOutboxEventHandler handler = new MarketHaltOutboxEventHandler(
        new ObjectMapper(),
        matchingCommandPort,
        new ConfiguredTrustedTradingActorIssuer("test-trading-permission"),
        "test-trading-permission"
    );

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void haltsMarketUnderTheTrustedTradingActorAndRestoresContext() {
        AtomicReference<Authentication> seen = new AtomicReference<>();
        doAnswer(invocation -> {
            seen.set(SecurityContextHolder.getContext().getAuthentication());
            return null;
        }).when(matchingCommandPort).haltMarket(any());

        handler.handle(new OutboxMessage(UUID.randomUUID(), "MARKET", "BTC-USDT", "TRADING.MARKET_HALTED",
            "{\"marketSymbol\":\"BTC-USDT\"}", 0, Instant.now()));

        verify(matchingCommandPort).haltMarket(new MatchingCommandPort.HaltMarketCommand("BTC-USDT"));
        assertThat(seen.get()).isInstanceOf(TrustedTradingAuthentication.class);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
