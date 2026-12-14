package com.helium.core.matching.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "matching_orders")
public class BookOrder {
    @Id
    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "request_hash", nullable = false, updatable = false, length = 64)
    private String requestHash;

    @Column(name = "market_symbol", nullable = false, updatable = false, length = 80)
    private String marketSymbol;

    @Enumerated(EnumType.STRING)
    @Column(name = "side", nullable = false, updatable = false, length = 20)
    private MatchingOrderSide side;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_type", nullable = false, updatable = false, length = 20)
    private MatchingOrderType orderType;

    @Column(name = "quantity", nullable = false, updatable = false, precision = 38, scale = 18)
    private BigDecimal quantity;

    @Column(name = "remaining_quantity", nullable = false, precision = 38, scale = 18)
    private BigDecimal remainingQuantity;

    @Column(name = "limit_price", nullable = false, updatable = false, precision = 38, scale = 18)
    private BigDecimal limitPrice;

    /**
     * Stop-price used by STOP_LIMIT orders. Null for all other order types.
     * A BUY stop is triggered when lastTradePrice >= stopPrice.
     * A SELL stop is triggered when lastTradePrice <= stopPrice.
     */
    @Column(name = "stop_price", precision = 38, scale = 18)
    private BigDecimal stopPrice;

    @Column(name = "time_in_force", nullable = false, updatable = false, length = 20)
    private String timeInForce;

    /**
     * The user who owns the order, used for self-trade prevention. Nullable for rows written
     * before V37 and for internal/synthetic orders.
     */
    @Column(name = "owner_id", updatable = false)
    private UUID ownerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 40)
    private MatchingOrderStatus status;

    @Column(name = "received_sequence", nullable = false, updatable = false)
    private long receivedSequence;

    @Column(name = "last_order_offset", nullable = false)
    private long lastOrderOffset;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // Nullable on purpose: the id is assigned by the caller, so Spring Data can only tell a new
    // order from a stored one by a null version. With a primitive it would merge() new orders,
    // leaving the in-memory taker detached and stale, and a later save (e.g. cancelling an
    // IOC/MARKET remainder after a fill) would fail with an optimistic-locking error.
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected BookOrder() {
    }

    private BookOrder(
        UUID orderId,
        String requestHash,
        String marketSymbol,
        MatchingOrderSide side,
        MatchingOrderType orderType,
        BigDecimal quantity,
        BigDecimal limitPrice,
        BigDecimal stopPrice,
        String timeInForce,
        UUID ownerId,
        MatchingOrderStatus initialStatus,
        long receivedSequence,
        Instant now
    ) {
        this.orderId = Objects.requireNonNull(orderId, "orderId");
        this.requestHash = MatchingText.require(requestHash, "requestHash", 64);
        this.marketSymbol = MatchingText.market(marketSymbol);
        this.side = Objects.requireNonNull(side, "side");
        this.orderType = Objects.requireNonNull(orderType, "orderType");
        this.quantity = MatchingNumbers.positive(quantity, "quantity");
        this.remainingQuantity = this.quantity;
        this.limitPrice = MatchingNumbers.positive(limitPrice, "limitPrice");
        this.stopPrice = stopPrice == null ? null : MatchingNumbers.positive(stopPrice, "stopPrice");
        this.timeInForce = Objects.requireNonNull(timeInForce, "timeInForce");
        this.ownerId = ownerId;
        if (receivedSequence < 1) {
            throw new MatchingValidationException("received sequence must be positive");
        }
        this.receivedSequence = receivedSequence;
        this.lastOrderOffset = 1;
        this.status = Objects.requireNonNull(initialStatus, "initialStatus");
        this.createdAt = Objects.requireNonNull(now, "now");
        this.updatedAt = now;
    }

    /** Factory for LIMIT, MARKET, and POST_ONLY orders — starts ACTIVE, GTC, no owner. */
    public static BookOrder accept(
        UUID orderId,
        String requestHash,
        String marketSymbol,
        MatchingOrderSide side,
        MatchingOrderType orderType,
        BigDecimal quantity,
        BigDecimal limitPrice,
        long receivedSequence,
        Instant now
    ) {
        return accept(orderId, requestHash, marketSymbol, side, orderType, quantity, limitPrice,
            "GTC", null, receivedSequence, now);
    }

    /**
     * Factory for LIMIT, MARKET, and POST_ONLY orders — starts ACTIVE.
     *
     * <p>For MARKET orders {@code limitPrice} is the protection price: the highest price a BUY may
     * pay (the price its funds were reserved at) or the lowest price a SELL accepts.
     */
    public static BookOrder accept(
        UUID orderId,
        String requestHash,
        String marketSymbol,
        MatchingOrderSide side,
        MatchingOrderType orderType,
        BigDecimal quantity,
        BigDecimal limitPrice,
        String timeInForce,
        UUID ownerId,
        long receivedSequence,
        Instant now
    ) {
        return new BookOrder(
            orderId, requestHash, marketSymbol, side, orderType,
            quantity, limitPrice, null, timeInForce == null ? "GTC" : timeInForce, ownerId,
            MatchingOrderStatus.ACTIVE, receivedSequence, now
        );
    }

    /** Factory for STOP_LIMIT orders — starts STOP_PENDING. Requires stopPrice. */
    public static BookOrder acceptStop(
        UUID orderId,
        String requestHash,
        String marketSymbol,
        MatchingOrderSide side,
        BigDecimal quantity,
        BigDecimal limitPrice,
        BigDecimal stopPrice,
        String timeInForce,
        long receivedSequence,
        Instant now
    ) {
        return acceptStop(orderId, requestHash, marketSymbol, side, quantity, limitPrice, stopPrice,
            timeInForce, null, receivedSequence, now);
    }

    /** Factory for STOP_LIMIT orders with an owner, used for self-trade prevention after release. */
    public static BookOrder acceptStop(
        UUID orderId,
        String requestHash,
        String marketSymbol,
        MatchingOrderSide side,
        BigDecimal quantity,
        BigDecimal limitPrice,
        BigDecimal stopPrice,
        String timeInForce,
        UUID ownerId,
        long receivedSequence,
        Instant now
    ) {
        Objects.requireNonNull(stopPrice, "stopPrice is required for STOP_LIMIT orders");
        return new BookOrder(
            orderId, requestHash, marketSymbol, side, MatchingOrderType.STOP_LIMIT,
            quantity, limitPrice, stopPrice, timeInForce == null ? "GTC" : timeInForce, ownerId,
            MatchingOrderStatus.STOP_PENDING, receivedSequence, now
        );
    }

    /**
     * Releases a stop-limit order into the active book.
     * Transitions STOP_PENDING → ACTIVE and clears the stopPrice to free the partial index slot.
     */
    public long release(Instant now) {
        if (status != MatchingOrderStatus.STOP_PENDING) {
            throw new MatchingValidationException("only STOP_PENDING orders can be released");
        }
        this.status = MatchingOrderStatus.ACTIVE;
        this.stopPrice = null;
        this.lastOrderOffset++;
        this.updatedAt = Objects.requireNonNull(now, "now");
        return lastOrderOffset;
    }

    /**
     * Returns true when a trade at {@code lastTradePrice} should trigger this stop-limit order.
     * Convention: BUY stop fires when price rises to or above the stop; SELL stop fires when
     * price falls to or below the stop.
     */
    public boolean isStopTriggered(BigDecimal lastTradePrice) {
        if (status != MatchingOrderStatus.STOP_PENDING || stopPrice == null) {
            return false;
        }
        if (side == MatchingOrderSide.BUY) {
            return lastTradePrice.compareTo(stopPrice) >= 0;
        }
        return lastTradePrice.compareTo(stopPrice) <= 0;
    }

    public boolean crosses(BookOrder restingOrder) {
        if (!matchable() || !restingOrder.matchable() || side == restingOrder.side) {
            return false;
        }
        // MARKET orders carry their protection price as limitPrice, so the same comparison caps
        // how far a market order may sweep the book.
        if (side == MatchingOrderSide.BUY) {
            return limitPrice.compareTo(restingOrder.limitPrice) >= 0;
        }
        return limitPrice.compareTo(restingOrder.limitPrice) <= 0;
    }

    public long fill(BigDecimal fillQuantity, Instant now) {
        BigDecimal normalizedFill = MatchingNumbers.positive(fillQuantity, "fillQuantity");
        BigDecimal nextRemaining = remainingQuantity.subtract(normalizedFill).stripTrailingZeros();
        if (nextRemaining.signum() < 0) {
            throw new MatchingValidationException("fill quantity exceeds remaining quantity");
        }
        this.lastOrderOffset++;
        this.remainingQuantity = nextRemaining;
        this.status = nextRemaining.signum() == 0 ? MatchingOrderStatus.FILLED : MatchingOrderStatus.PARTIALLY_FILLED;
        this.updatedAt = Objects.requireNonNull(now, "now");
        return lastOrderOffset;
    }

    /** True when both orders belong to the same known user (self-trade). */
    public boolean sameOwnerAs(BookOrder other) {
        return ownerId != null && other != null && ownerId.equals(other.ownerId);
    }

    /** Resting or stop-pending orders can still be cancelled or expired. */
    public boolean cancellable() {
        return matchable() || status == MatchingOrderStatus.STOP_PENDING;
    }

    public long cancel(Instant now) {
        if (!cancellable()) {
            throw new MatchingValidationException("order is not cancellable");
        }
        this.lastOrderOffset++;
        this.status = MatchingOrderStatus.CANCELLED;
        this.updatedAt = Objects.requireNonNull(now, "now");
        return lastOrderOffset;
    }

    public long expire(Instant now) {
        if (!cancellable()) {
            throw new MatchingValidationException("order is not expirable");
        }
        this.lastOrderOffset++;
        this.status = MatchingOrderStatus.EXPIRED;
        this.updatedAt = Objects.requireNonNull(now, "now");
        return lastOrderOffset;
    }

    public long reject(Instant now) {
        if (status != MatchingOrderStatus.ACTIVE && status != MatchingOrderStatus.STOP_PENDING) {
            throw new MatchingValidationException("order cannot be rejected in status " + status);
        }
        this.lastOrderOffset++;
        this.status = MatchingOrderStatus.REJECTED;
        this.updatedAt = Objects.requireNonNull(now, "now");
        return lastOrderOffset;
    }

    public boolean samePayload(String requestHash) {
        return this.requestHash.equals(requestHash);
    }

    public boolean matchable() {
        return status.matchable() && remainingQuantity.signum() > 0;
    }

    public UUID orderId() {
        return orderId;
    }

    public String requestHash() {
        return requestHash;
    }

    public String marketSymbol() {
        return marketSymbol;
    }

    public MatchingOrderSide side() {
        return side;
    }

    public MatchingOrderType orderType() {
        return orderType;
    }

    public BigDecimal remainingQuantity() {
        return remainingQuantity;
    }

    public BigDecimal limitPrice() {
        return limitPrice;
    }

    public BigDecimal stopPrice() {
        return stopPrice;
    }

    public String timeInForce() {
        return timeInForce;
    }

    public UUID ownerId() {
        return ownerId;
    }

    public BigDecimal quantity() {
        return quantity;
    }

    public MatchingOrderStatus status() {
        return status;
    }

    public long receivedSequence() {
        return receivedSequence;
    }

    public long lastOrderOffset() {
        return lastOrderOffset;
    }
}
