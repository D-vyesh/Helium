package com.helium.core.app.api;

import com.helium.core.admin.application.AdminAuditService;
import com.helium.core.admin.application.AdminSecurityService;
import com.helium.core.admin.domain.AdminAuditAction;
import com.helium.core.matching.application.MarketStateControlService;
import com.helium.core.matching.application.MatchingCommandPort;
import com.helium.core.matching.application.TrustedTradingActorIssuer;
import com.helium.core.trading.infrastructure.MarketRepository;
import java.time.Instant;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin halt and resume of a market's matching. A manual halt is not lifted by the circuit-breaker
 * scheduler; only {@link #resume} reopens the market (through an auction uncross). Every change is
 * written to the admin audit log with the admin's id and reason.
 */
@Service
public class MarketHaltAdminService {
    private final AdminSecurityService securityService;
    private final AdminAuditService auditService;
    private final MatchingCommandPort matchingCommandPort;
    private final MarketStateControlService marketStateControlService;
    private final TrustedTradingActorIssuer tradingActorIssuer;
    private final MarketRepository marketRepository;
    private final String tradingPermission;

    public MarketHaltAdminService(
        AdminSecurityService securityService,
        AdminAuditService auditService,
        MatchingCommandPort matchingCommandPort,
        MarketStateControlService marketStateControlService,
        TrustedTradingActorIssuer tradingActorIssuer,
        MarketRepository marketRepository,
        @Value("${helium.trading.actor-permission:local-dev-trading-permission}") String tradingPermission
    ) {
        this.securityService = securityService;
        this.auditService = auditService;
        this.matchingCommandPort = matchingCommandPort;
        this.marketStateControlService = marketStateControlService;
        this.tradingActorIssuer = tradingActorIssuer;
        this.marketRepository = marketRepository;
        this.tradingPermission = tradingPermission;
    }

    public MarketHaltStatus status(String marketSymbol) {
        securityService.requireAdminActor();
        return view(requireMarket(marketSymbol));
    }

    @Transactional
    public MarketHaltStatus halt(String marketSymbol, String reason) {
        String actorId = securityService.requireAdminActor();
        String market = requireMarket(marketSymbol);
        asTradingSystem(() -> matchingCommandPort.haltMarket(new MatchingCommandPort.HaltMarketCommand(market, true)));
        auditService.record(AdminAuditAction.TRADING_HALTED, actorId, "MARKET", market, reason);
        return view(market);
    }

    @Transactional
    public MarketHaltStatus resume(String marketSymbol, String reason) {
        String actorId = securityService.requireAdminActor();
        String market = requireMarket(marketSymbol);
        asTradingSystem(() -> matchingCommandPort.uncrossAndResume(new MatchingCommandPort.ResumeMarketCommand(market)));
        auditService.record(AdminAuditAction.TRADING_RESUMED, actorId, "MARKET", market, reason);
        return view(market);
    }

    private String requireMarket(String marketSymbol) {
        String market = marketSymbol == null ? "" : marketSymbol.trim().toUpperCase(Locale.ROOT);
        if (market.isEmpty() || !marketRepository.existsById(market)) {
            throw new IllegalArgumentException("market " + market + " does not exist");
        }
        return market;
    }

    private MarketHaltStatus view(String market) {
        MarketStateControlService.MarketStateView state = marketStateControlService.view(market);
        return new MarketHaltStatus(state.marketSymbol(), state.status().name(), state.manualHalt(), state.statusChangedAt());
    }

    /** The matching engine accepts market-state commands only from the trusted trading actor. */
    private void asTradingSystem(Runnable command) {
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        try {
            SecurityContextHolder.getContext().setAuthentication(tradingActorIssuer.issueTradingActor(tradingPermission));
            command.run();
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
        }
    }

    /**
     * @param status          ACTIVE, HALTED or AUCTION
     * @param manualHalt      true when an admin halted the market (no automatic resume)
     * @param statusChangedAt when the status last changed; null for a market that never traded
     */
    public record MarketHaltStatus(String market, String status, boolean manualHalt, Instant statusChangedAt) {}
}
