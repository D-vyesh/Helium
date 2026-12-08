package com.helium.core.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.helium.core.app.HeliumCoreApplication;
import com.helium.core.authuser.CapturingEmailService;
import com.helium.core.authuser.application.EmailVerificationPort;
import com.helium.core.authuser.application.RegistrationCommand;
import com.helium.core.authuser.application.RegistrationPort;
import com.helium.core.authuser.application.RegistrationResult;
import com.helium.core.authuser.application.SecurityContextData;
import com.helium.core.ledger.application.CreateLedgerAccountCommand;
import com.helium.core.ledger.application.LedgerAccountPort;
import com.helium.core.ledger.application.LedgerAccountView;
import com.helium.core.ledger.application.LedgerPostingCommand;
import com.helium.core.ledger.application.LedgerPostingPort;
import com.helium.core.ledger.application.PostingLineCommand;
import com.helium.core.ledger.domain.AuditMetadata;
import com.helium.core.ledger.domain.BalanceType;
import com.helium.core.ledger.domain.LedgerAccountOwnerType;
import com.helium.core.ledger.domain.LedgerTransactionType;
import com.helium.core.ledger.domain.PostingDirection;
import com.helium.core.trading.application.OrderPlacementPort;
import com.helium.core.trading.domain.FeeAssetType;
import com.helium.core.trading.domain.FeeSchedule;
import com.helium.core.trading.domain.Market;
import com.helium.core.trading.domain.Order;
import com.helium.core.trading.domain.OrderSide;
import com.helium.core.trading.domain.OrderStatus;
import com.helium.core.trading.domain.OrderType;
import com.helium.core.trading.domain.TimeInForce;
import com.helium.core.trading.infrastructure.FeeScheduleRepository;
import com.helium.core.trading.infrastructure.MarketRepository;
import com.helium.core.trading.infrastructure.OrderRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * End-to-end placement of MARKET, STOP_LIMIT and POST_ONLY orders through trading, the matching
 * engine, settlement and the ledger against a real Postgres. Before V36 every one of these failed
 * at insert on the V6/V8 check constraints.
 */
@SpringBootTest(classes = HeliumCoreApplication.class)
@ActiveProfiles("matching-engine")
@Testcontainers(disabledWithoutDocker = true)
class OrderTypesEndToEndPostgresIntegrationTest {
    private static final SecurityContextData CONTEXT = new SecurityContextData("127.0.0.1", "order-types-test");
    private static final String PASSWORD = "Initial-password-123";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired private RegistrationPort registrationPort;
    @Autowired private EmailVerificationPort emailVerificationPort;
    @Autowired private OrderPlacementPort orderPlacementPort;
    @Autowired private MarketRepository marketRepository;
    @Autowired private FeeScheduleRepository feeScheduleRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private LedgerAccountPort ledgerAccountPort;
    @Autowired private LedgerPostingPort ledgerPostingPort;
    @Autowired private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        // Keep the volatility breaker out of these price-path scenarios.
        registry.add("helium.trading.circuit-breaker.halt-threshold", () -> "10");
    }

    @BeforeEach
    void clearData() {
        SecurityContextHolder.clearContext();
        jdbcTemplate.execute("""
            truncate table
                market_data_order_book_deltas,
                market_data_order_book_snapshots,
                market_data_candles,
                market_data_tickers,
                market_data_public_trades,
                market_data_sequences,
                matching_executions,
                matching_orders,
                matching_sequences,
                matching_market_state,
                trading_order_history,
                trading_settlement_instructions,
                trading_order_reservations,
                trading_fee_schedules,
                trading_orders,
                trading_markets,
                ledger_idempotency_records,
                ledger_posting_lines,
                ledger_transactions,
                ledger_balance_snapshots,
                ledger_accounts,
                auth_security_audit_events,
                auth_login_attempt_throttles,
                auth_mfa_methods,
                auth_password_reset_tokens,
                auth_email_verification_tokens,
                auth_role_grants,
                auth_user_sessions,
                auth_credentials,
                auth_user_accounts
            cascade
            """);
        configureMarket();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void marketBuyFillsUpToProtectionPriceAndReleasesUnusedReservation() {
        UUID seller = activeUser("market-seller@example.com");
        UUID buyer = activeUser("market-buyer@example.com");
        fund(seller, "BTC", "5.00");
        fund(buyer, "USD", "1000.00");

        authenticateAs(seller);
        place("ask-100", OrderSide.SELL, OrderType.LIMIT, TimeInForce.GTC, "1.0", "100.00", null);
        place("ask-150", OrderSide.SELL, OrderType.LIMIT, TimeInForce.GTC, "1.0", "150.00", null);

        authenticateAs(buyer);
        UUID marketBuy = place("market-buy", OrderSide.BUY, OrderType.MARKET, TimeInForce.IOC, "2.0", "120.00", null);

        Order order = orderRepository.findById(marketBuy).orElseThrow();
        assertThat(order.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.filledQuantity()).isEqualByComparingTo("1.0");
        assertThat(balance(buyer, "BTC", "AVAILABLE")).isEqualByComparingTo("1.00");
        assertThat(balance(buyer, "USD", "AVAILABLE")).isEqualByComparingTo("900.00");
        assertThat(balance(buyer, "USD", "LOCKED")).isEqualByComparingTo("0.00");
        assertThat(countRows("matching_executions", "price > 120")).isZero();
    }

    @Test
    void marketSellWithoutPriceSettlesAgainstBestBid() {
        UUID buyer = activeUser("market-sell-buyer@example.com");
        UUID seller = activeUser("market-sell-seller@example.com");
        fund(buyer, "USD", "1000.00");
        fund(seller, "BTC", "1.00");

        authenticateAs(buyer);
        UUID bid = place("bid-100", OrderSide.BUY, OrderType.LIMIT, TimeInForce.GTC, "1.0", "100.00", null);

        authenticateAs(seller);
        UUID marketSell = place("market-sell", OrderSide.SELL, OrderType.MARKET, TimeInForce.IOC, "1.0", null, null);

        assertThat(orderRepository.findById(marketSell).orElseThrow().status()).isEqualTo(OrderStatus.FILLED);
        assertThat(orderRepository.findById(bid).orElseThrow().status()).isEqualTo(OrderStatus.FILLED);
        assertThat(balance(seller, "USD", "AVAILABLE")).isEqualByComparingTo("100.00");
    }

    @Test
    void postOnlyRestsWhenPassiveAndIsRejectedWhenItWouldCross() {
        UUID seller = activeUser("post-only-seller@example.com");
        UUID buyer = activeUser("post-only-buyer@example.com");
        fund(seller, "BTC", "1.00");
        fund(buyer, "USD", "1000.00");

        authenticateAs(seller);
        place("ask-post", OrderSide.SELL, OrderType.LIMIT, TimeInForce.GTC, "1.0", "100.00", null);

        authenticateAs(buyer);
        UUID crossing = place("post-cross", OrderSide.BUY, OrderType.POST_ONLY, TimeInForce.GTC, "1.0", "100.00", null);
        UUID passive = place("post-rest", OrderSide.BUY, OrderType.POST_ONLY, TimeInForce.GTC, "1.0", "99.00", null);

        assertThat(orderRepository.findById(crossing).orElseThrow().status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(orderRepository.findById(passive).orElseThrow().status()).isEqualTo(OrderStatus.OPEN);
        assertThat(countRows("matching_executions", "true")).isZero();
        assertThat(balance(buyer, "USD", "LOCKED")).isEqualByComparingTo("99.00");
    }

    @Test
    void stopLimitWaitsThenTriggersAndFills() {
        UUID seller = activeUser("stop-seller@example.com");
        UUID trader = activeUser("stop-trader@example.com");
        UUID stopOwner = activeUser("stop-owner@example.com");
        fund(seller, "BTC", "2.00");
        fund(trader, "USD", "1000.00");
        fund(stopOwner, "USD", "1000.00");

        authenticateAs(stopOwner);
        UUID stop = place("stop-buy", OrderSide.BUY, OrderType.STOP_LIMIT, TimeInForce.GTC, "1.0", "102.00", "101.00");
        assertThat(orderRepository.findById(stop).orElseThrow().status()).isEqualTo(OrderStatus.STOP_PENDING);

        authenticateAs(seller);
        place("ask-101", OrderSide.SELL, OrderType.LIMIT, TimeInForce.GTC, "2.0", "101.00", null);

        authenticateAs(trader);
        place("lift-101", OrderSide.BUY, OrderType.LIMIT, TimeInForce.GTC, "1.0", "101.00", null);

        Order triggered = orderRepository.findById(stop).orElseThrow();
        assertThat(triggered.status()).isEqualTo(OrderStatus.FILLED);
        assertThat(balance(stopOwner, "BTC", "AVAILABLE")).isEqualByComparingTo("1.00");
        assertThat(balance(stopOwner, "USD", "AVAILABLE")).isEqualByComparingTo("899.00");
    }

    @Test
    void selfCrossIsPreventedWithoutSuspendingTheUser() {
        UUID user = activeUser("self-cross@example.com");
        fund(user, "BTC", "1.00");
        fund(user, "USD", "1000.00");

        authenticateAs(user);
        UUID ask = place("self-ask", OrderSide.SELL, OrderType.LIMIT, TimeInForce.GTC, "1.0", "100.00", null);
        UUID bid = place("self-bid", OrderSide.BUY, OrderType.LIMIT, TimeInForce.GTC, "1.0", "100.00", null);

        assertThat(orderRepository.findById(ask).orElseThrow().status()).isEqualTo(OrderStatus.OPEN);
        assertThat(orderRepository.findById(bid).orElseThrow().status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(countRows("matching_executions", "true")).isZero();
        assertThat(jdbcTemplate.queryForObject("select status from auth_user_accounts where id = ?", String.class, user))
            .isEqualTo("ACTIVE");
    }

    @Test
    void immediateOrCancelLimitCancelsRemainder() {
        UUID seller = activeUser("ioc-seller@example.com");
        UUID buyer = activeUser("ioc-buyer@example.com");
        fund(seller, "BTC", "1.00");
        fund(buyer, "USD", "1000.00");

        authenticateAs(seller);
        place("ioc-ask", OrderSide.SELL, OrderType.LIMIT, TimeInForce.GTC, "1.0", "100.00", null);
        authenticateAs(buyer);
        UUID ioc = place("ioc-bid", OrderSide.BUY, OrderType.LIMIT, TimeInForce.IOC, "3.0", "100.00", null);

        Order order = orderRepository.findById(ioc).orElseThrow();
        assertThat(order.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.filledQuantity()).isEqualByComparingTo("1.0");
        assertThat(balance(buyer, "USD", "LOCKED")).isEqualByComparingTo("0.00");
    }

    private UUID place(String clientOrderId, OrderSide side, OrderType type, TimeInForce tif,
                       String quantity, String limitPrice, String stopPrice) {
        return orderPlacementPort.placeOrder(new OrderPlacementPort.PlaceOrderCommand(
            clientOrderId,
            "BTC-USD",
            side,
            type,
            tif,
            new BigDecimal(quantity),
            limitPrice == null ? null : new BigDecimal(limitPrice),
            stopPrice == null ? null : new BigDecimal(stopPrice)
        ));
    }

    private void configureMarket() {
        marketRepository.save(Market.register(
            "BTC-USD", "BTC", "USD", 2, 8,
            new BigDecimal("0.001"), new BigDecimal("10.00"), true, Clock.systemUTC().instant()
        ));
        feeScheduleRepository.save(FeeSchedule.configure(
            "BTC-USD", BigDecimal.ZERO, BigDecimal.ZERO, FeeAssetType.QUOTE, true, Clock.systemUTC().instant()
        ));
    }

    private UUID activeUser(String email) {
        SecurityContextHolder.clearContext();
        RegistrationResult result = registrationPort.register(new RegistrationCommand(email, "Order Types User", PASSWORD, CONTEXT));
        emailVerificationPort.verify(CapturingEmailService.verificationToken(email), CONTEXT);
        return result.userId();
    }

    private void fund(UUID userId, String assetCode, String amount) {
        LedgerAccountView external = ledgerAccountPort.openAccount(new CreateLedgerAccountCommand(
            LedgerAccountOwnerType.EXTERNAL, "order-types:external:" + assetCode, assetCode, BalanceType.EXTERNAL));
        LedgerAccountView userAvailable = ledgerAccountPort.openAccount(new CreateLedgerAccountCommand(
            LedgerAccountOwnerType.USER, userId.toString(), assetCode, BalanceType.AVAILABLE));
        String reference = "order-types:fund:" + userId + ":" + assetCode + ":" + amount;
        ledgerPostingPort.post(new LedgerPostingCommand(
            LedgerTransactionType.DEPOSIT,
            reference,
            reference,
            "fund order types test account",
            AuditMetadata.of("test", "order-types-test", userId.toString(), assetCode, "test funding"),
            List.of(
                new PostingLineCommand(external.accountId(), PostingDirection.DEBIT, new BigDecimal(amount)),
                new PostingLineCommand(userAvailable.accountId(), PostingDirection.CREDIT, new BigDecimal(amount))
            )
        ));
    }

    private void authenticateAs(UUID userId) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            userId.toString(), "test", AuthorityUtils.NO_AUTHORITIES));
    }

    private BigDecimal balance(UUID userId, String assetCode, String balanceType) {
        List<BigDecimal> balances = jdbcTemplate.queryForList(
            """
            select snapshot.current_balance
            from ledger_balance_snapshots snapshot
            join ledger_accounts account on account.id = snapshot.account_id
            where account.owner_type = 'USER'
              and account.owner_id = ?
              and account.asset_code = ?
              and account.balance_type = ?
            """,
            BigDecimal.class, userId.toString(), assetCode, balanceType);
        return balances.isEmpty() || balances.get(0) == null ? BigDecimal.ZERO : balances.get(0);
    }

    private long countRows(String tableName, String whereClause) {
        Long count = jdbcTemplate.queryForObject("select count(*) from " + tableName + " where " + whereClause, Long.class);
        return count == null ? 0 : count;
    }
}
