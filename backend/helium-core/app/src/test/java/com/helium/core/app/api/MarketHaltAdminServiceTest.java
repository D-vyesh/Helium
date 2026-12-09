package com.helium.core.app.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.helium.core.admin.application.AdminAuditService;
import com.helium.core.admin.application.AdminSecurityService;
import com.helium.core.admin.domain.AdminAuditAction;
import com.helium.core.admin.domain.AdminValidationException;
import com.helium.core.matching.application.MarketStateControlService;
import com.helium.core.matching.application.MatchingCommandPort;
import com.helium.core.matching.application.TrustedTradingActorIssuer;
import com.helium.core.matching.domain.MarketMatchingStatus;
import com.helium.core.trading.infrastructure.MarketRepository;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

class MarketHaltAdminServiceTest {
    private final Authentication admin = new TestingAuthenticationToken("admin", "n/a", "ROLE_ADMIN");
    private final Authentication tradingActor = new TestingAuthenticationToken("trading-system", "n/a");
    private AdminSecurityService securityService;
    private AdminAuditService auditService;
    private MatchingCommandPort matchingCommandPort;
    private MarketStateControlService stateService;
    private MarketHaltAdminService service;

    @BeforeEach
    void setUp() {
        securityService = mock(AdminSecurityService.class);
        when(securityService.requireAdminActor()).thenReturn("admin-1");
        auditService = mock(AdminAuditService.class);
        matchingCommandPort = mock(MatchingCommandPort.class);
        stateService = mock(MarketStateControlService.class);
        TrustedTradingActorIssuer issuer = mock(TrustedTradingActorIssuer.class);
        when(issuer.issueTradingActor("perm")).thenReturn(tradingActor);
        MarketRepository marketRepository = mock(MarketRepository.class);
        when(marketRepository.existsById("BTC-USDT")).thenReturn(true);
        service = new MarketHaltAdminService(securityService, auditService, matchingCommandPort, stateService, issuer, marketRepository, "perm");
        SecurityContextHolder.getContext().setAuthentication(admin);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void haltIsManualRunsAsTheTradingActorAndIsAudited() {
        AtomicReference<Authentication> seenBy = new AtomicReference<>();
        doAnswer(invocation -> {
            seenBy.set(SecurityContextHolder.getContext().getAuthentication());
            return null;
        }).when(matchingCommandPort).haltMarket(any());
        when(stateService.view("BTC-USDT")).thenReturn(new MarketStateControlService.MarketStateView(
            "BTC-USDT", MarketMatchingStatus.HALTED, true, Instant.parse("2026-12-08T10:00:00Z")
        ));

        MarketHaltAdminService.MarketHaltStatus status = service.halt("btc-usdt", "exchange incident");

        verify(matchingCommandPort).haltMarket(new MatchingCommandPort.HaltMarketCommand("BTC-USDT", true));
        assertThat(seenBy.get()).isSameAs(tradingActor);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).as("admin context restored").isSameAs(admin);
        verify(auditService).record(AdminAuditAction.TRADING_HALTED, "admin-1", "MARKET", "BTC-USDT", "exchange incident");
        assertThat(status.status()).isEqualTo("HALTED");
        assertThat(status.manualHalt()).isTrue();
    }

    @Test
    void resumeUncrossesAndIsAudited() {
        when(stateService.view("BTC-USDT")).thenReturn(new MarketStateControlService.MarketStateView(
            "BTC-USDT", MarketMatchingStatus.ACTIVE, false, Instant.parse("2026-12-08T11:00:00Z")
        ));

        MarketHaltAdminService.MarketHaltStatus status = service.resume("BTC-USDT", "incident resolved");

        verify(matchingCommandPort).uncrossAndResume(new MatchingCommandPort.ResumeMarketCommand("BTC-USDT"));
        verify(auditService).record(AdminAuditAction.TRADING_RESUMED, "admin-1", "MARKET", "BTC-USDT", "incident resolved");
        assertThat(status.status()).isEqualTo("ACTIVE");
    }

    @Test
    void unknownMarketIsRefusedBeforeTouchingMatching() {
        assertThatThrownBy(() -> service.halt("DOGE-USDT", "test"))
            .isInstanceOf(IllegalArgumentException.class);
        verify(matchingCommandPort, never()).haltMarket(any());
    }

    @Test
    void nonAdminIsRefused() {
        when(securityService.requireAdminActor()).thenThrow(new AdminValidationException("admin operation is not authorized"));

        assertThatThrownBy(() -> service.halt("BTC-USDT", "test")).isInstanceOf(AdminValidationException.class);
        verify(matchingCommandPort, never()).haltMarket(any());
        verify(auditService, never()).record(any(), any(), any(), any(), any());
    }
}
