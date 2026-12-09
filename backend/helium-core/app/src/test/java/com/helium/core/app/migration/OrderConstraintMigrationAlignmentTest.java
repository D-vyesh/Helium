package com.helium.core.app.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.helium.core.matching.domain.MarketMatchingStatus;
import com.helium.core.matching.domain.MatchingOrderStatus;
import com.helium.core.matching.domain.MatchingOrderType;
import com.helium.core.trading.domain.OrderStatus;
import com.helium.core.trading.domain.OrderType;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Guards against the Java order enums drifting from the database check constraints again
 * (V6/V8 only allowed LIMIT/MARKET, so STOP_LIMIT, POST_ONLY, STOP_PENDING, SUSPICIOUS and
 * AUCTION rows failed at insert). Runs without a database: it reads the latest definition of each
 * constraint from V36 and compares the allowed literals with the enum constants.
 */
class OrderConstraintMigrationAlignmentTest {
    private static final String MIGRATION = "db/migration/V36__order_constraints_alignment.sql";

    @Test
    void tradingOrderTypeConstraintMatchesOrderTypeEnum() throws IOException {
        assertThat(allowedValues("ck_trading_orders_type")).isEqualTo(names(OrderType.values()));
    }

    @Test
    void tradingOrderStatusConstraintsMatchOrderStatusEnum() throws IOException {
        assertThat(allowedValues("ck_trading_orders_status")).isEqualTo(names(OrderStatus.values()));
        assertThat(allowedValues("ck_trading_order_history_status")).isEqualTo(names(OrderStatus.values()));
    }

    @Test
    void matchingOrderConstraintsMatchMatchingEnums() throws IOException {
        assertThat(allowedValues("ck_matching_orders_type")).isEqualTo(names(MatchingOrderType.values()));
        assertThat(allowedValues("ck_matching_orders_status")).isEqualTo(names(MatchingOrderStatus.values()));
    }

    @Test
    void matchingStatusRemainingConstraintsCoverEveryMatchingStatus() throws IOException {
        assertThat(allowedValues("ck_matching_orders_status_remaining")).isEqualTo(names(MatchingOrderStatus.values()));
        assertThat(allowedValues("ck_matching_orders_status_remaining_strict")).isEqualTo(names(MatchingOrderStatus.values()));
    }

    @Test
    void marketStateConstraintMatchesMarketMatchingStatusEnum() throws IOException {
        assertThat(allowedValues("ck_matching_market_state_status")).isEqualTo(names(MarketMatchingStatus.values()));
    }

    private static Set<String> allowedValues(String constraint) throws IOException {
        String sql = migration();
        Matcher matcher = Pattern.compile(
            "add constraint " + constraint + "[ \\t\\r\\n]+check[ \\t\\r\\n]*[(](.*?)[)];",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE
        ).matcher(sql);
        assertThat(matcher.find()).as("constraint %s is re-created in %s", constraint, MIGRATION).isTrue();
        Matcher literal = Pattern.compile("'([A-Z_]+)'").matcher(matcher.group(1));
        Set<String> values = new LinkedHashSet<>();
        while (literal.find()) {
            values.add(literal.group(1));
        }
        return values.stream().sorted().collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static Set<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).sorted().collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static String migration() throws IOException {
        try (InputStream stream = OrderConstraintMigrationAlignmentTest.class.getClassLoader().getResourceAsStream(MIGRATION)) {
            assertThat(stream).as(MIGRATION).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
