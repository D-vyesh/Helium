package com.helium.core.trading.application;

import com.helium.core.matching.application.MatchingCommandPort;
import com.helium.core.matching.application.TrustedTradingActorIssuer;
import com.helium.core.trading.domain.Market;
import com.helium.core.trading.infrastructure.MarketRepository;
import com.helium.core.trading.infrastructure.OrderRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Scheduled job that expires {@code TimeInForce.DAY} orders when their market's business day
 * closes.
 *
 * <p>Every minute, for each enabled market, it works out the most recent close instant from the
 * market's {@code dayCloseTimeUtc} and expires every DAY order that is still open and was created
 * before that close. Because the rule is "created before the last close" rather than "it is the
 * close minute right now", closes missed while the application was down are caught up on the first
 * run after startup, and running again is harmless.
 *
 * <p>Each order is expired in its own transaction (a {@link TransactionTemplate}, since a
 * {@code @Transactional} method called from inside this class would bypass the proxy), so one
 * failure cannot roll back the others.
 */
@Service
public class DayOrderExpirationScheduler {
    private static final Logger log = LoggerFactory.getLogger(DayOrderExpirationScheduler.class);

    private final MarketRepository marketRepository;
    private final OrderRepository orderRepository;
    private final ObjectProvider<MatchingCommandPort> matchingCommandPortProvider;
    private final TrustedTradingActorIssuer tradingActorIssuer;
    private final String tradingPermission;
    private final TransactionTemplate readTransaction;
    private final TransactionTemplate orderTransaction;
    private final Clock clock;

    public DayOrderExpirationScheduler(
        MarketRepository marketRepository,
        OrderRepository orderRepository,
        ObjectProvider<MatchingCommandPort> matchingCommandPortProvider,
        TrustedTradingActorIssuer tradingActorIssuer,
        @Value("${helium.trading.actor-permission:local-dev-trading-permission}") String tradingPermission,
        PlatformTransactionManager transactionManager,
        Clock clock
    ) {
        this.marketRepository = marketRepository;
        this.orderRepository = orderRepository;
        this.matchingCommandPortProvider = matchingCommandPortProvider;
        this.tradingActorIssuer = tradingActorIssuer;
        this.tradingPermission = tradingPermission;
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
        this.orderTransaction = new TransactionTemplate(transactionManager);
        this.orderTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    @Scheduled(cron = "0 * * * * *")
    public void expireDayOrders() {
        expireDueDayOrders();
    }

    /**
     * Expires open DAY orders created before each market's most recent close.
     *
     * @return how many orders were sent to the matching engine for expiry
     */
    public int expireDueDayOrders() {
        MatchingCommandPort matchingCommandPort = matchingCommandPortProvider.getIfAvailable();
        if (matchingCommandPort == null) {
            log.debug("MatchingCommandPort not available, skipping DAY order expiration");
            return 0;
        }
        Instant now = clock.instant();
        List<Market> markets = readTransaction.execute(status -> marketRepository.findByEnabledTrueOrderBySymbolAsc());
        int expired = 0;
        for (Market market : markets == null ? List.<Market>of() : markets) {
            expired += expireMarketDayOrders(market.symbol(), lastCloseBefore(now, market.dayCloseTimeUtc()), matchingCommandPort);
        }
        return expired;
    }

    private int expireMarketDayOrders(String marketSymbol, Instant lastClose, MatchingCommandPort matchingCommandPort) {
        List<UUID> dueOrderIds = readTransaction.execute(status ->
            orderRepository.findOpenDayOrderIdsCreatedBefore(marketSymbol, lastClose));
        if (dueOrderIds == null || dueOrderIds.isEmpty()) {
            return 0;
        }
        log.info("Expiring {} DAY orders for market {} (close at {})", dueOrderIds.size(), marketSymbol, lastClose);
        int expired = 0;
        for (UUID orderId : dueOrderIds) {
            try {
                orderTransaction.executeWithoutResult(status -> withTradingActor(() -> matchingCommandPort.expireOrder(
                    new MatchingCommandPort.ExpireOrderCommand(orderId, marketSymbol)
                )));
                expired++;
            } catch (RuntimeException ex) {
                log.error("Failed to expire DAY order {} in market {}", orderId, marketSymbol, ex);
            }
        }
        return expired;
    }

    /**
     * The most recent market close at or before {@code now}: today's close if it has passed,
     * otherwise yesterday's.
     */
    static Instant lastCloseBefore(Instant now, LocalTime closeTimeUtc) {
        LocalTime close = closeTimeUtc == null ? LocalTime.of(23, 59, 59) : closeTimeUtc;
        ZonedDateTime nowUtc = now.atZone(ZoneOffset.UTC);
        LocalDate today = nowUtc.toLocalDate();
        ZonedDateTime todayClose = today.atTime(close).atZone(ZoneOffset.UTC);
        return (todayClose.isAfter(nowUtc) ? todayClose.minusDays(1) : todayClose).toInstant();
    }

    private void withTradingActor(Runnable operation) {
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        try {
            SecurityContextHolder.getContext().setAuthentication(tradingActorIssuer.issueTradingActor(tradingPermission));
            operation.run();
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
        }
    }
}
