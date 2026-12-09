package com.helium.core.matching.application;

import com.helium.core.matching.domain.BookOrder;
import com.helium.core.matching.domain.Execution;
import com.helium.core.matching.domain.MarketMatchingState;
import com.helium.core.matching.domain.MarketMatchingStatus;
import com.helium.core.matching.domain.MatchingOrderSide;
import com.helium.core.matching.domain.MatchingOrderStatus;
import com.helium.core.matching.domain.MatchingOrderType;
import com.helium.core.matching.domain.MatchingText;
import com.helium.core.matching.domain.MatchingValidationException;
import com.helium.core.matching.domain.OrderBook;
import com.helium.core.matching.infrastructure.BookOrderRepository;
import com.helium.core.matching.infrastructure.ExecutionRepository;
import com.helium.core.matching.infrastructure.MarketMatchingStateRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Core matching engine: accepts orders and runs the price-time priority matching loop.
 *
 * <p>Supported order types:
 * <ul>
 *   <li><b>LIMIT</b>  — fill any crossing resting orders at the maker price. The remainder rests on
 *       the book for GTC/DAY, is cancelled for IOC, and FOK orders are rejected up front unless the
 *       whole quantity can fill.</li>
 *   <li><b>MARKET</b> — sweep the opposite side at best available prices, never past the protection
 *       price (for a BUY this is the price its funds were reserved at). Any unfilled remainder is
 *       cancelled immediately (market orders are always IOC).</li>
 *   <li><b>POST_ONLY</b> — like LIMIT but rejected if it would immediately match (maker-only guarantee).</li>
 *   <li><b>STOP_LIMIT</b> — saved as STOP_PENDING; released into the active book after a trade at or
 *       beyond the stop price. After release, treated as a normal LIMIT order with its own time in force.</li>
 * </ul>
 *
 * <p><b>Self-trade prevention:</b> when the next resting order the taker would hit belongs to the
 * same user, the engine stops matching and cancels the taker's remainder (expire-taker). The
 * resting order is left untouched. Already-executed fills of the taker stand.
 *
 * <p>Stop orders triggered by a taker's trades are released only after the taker has finished, so
 * an IOC/FOK taker is never interleaved with the stops it triggers.
 */
@Service
public class SubmitOrderService {
    static final String GTC = "GTC";
    static final String IOC = "IOC";
    static final String FOK = "FOK";
    /** Lowest representable price; a MARKET SELL without a floor accepts any bid. */
    static final BigDecimal MARKET_SELL_FLOOR = new BigDecimal("0.000000000000000001");

    private final BookOrderRepository orderRepository;
    private final ExecutionRepository executionRepository;
    private final MarketMatchingStateRepository stateRepository;
    private final MatchingSequenceService sequenceService;
    private final MatchingAdvisoryLockService lockService;
    private final MatchingEventPublisher eventPublisher;
    private final Clock clock;

    public SubmitOrderService(
        BookOrderRepository orderRepository,
        ExecutionRepository executionRepository,
        MarketMatchingStateRepository stateRepository,
        MatchingSequenceService sequenceService,
        MatchingAdvisoryLockService lockService,
        MatchingEventPublisher eventPublisher,
        Clock clock
    ) {
        this.orderRepository = orderRepository;
        this.executionRepository = executionRepository;
        this.stateRepository = stateRepository;
        this.sequenceService = sequenceService;
        this.lockService = lockService;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    @Transactional
    public void submit(MatchingCommandPort.SubmitOrderCommand command) {
        String marketSymbol = MatchingText.market(command.marketSymbol());
        MatchingOrderSide side = MatchingOrderSide.valueOf(command.side());
        MatchingOrderType orderType = MatchingOrderType.valueOf(command.orderType());
        String timeInForce = normalizeTimeInForce(orderType, command.timeInForce());

        validateTypeAndPrice(orderType, side, timeInForce, command);

        lockService.lockMarket(marketSymbol);

        MarketMatchingState state = stateRepository.findById(marketSymbol)
            .orElseGet(() -> MarketMatchingState.start(marketSymbol, clock.instant()));

        if (state.status() == MarketMatchingStatus.HALTED) {
            throw new MatchingValidationException("market matching is halted");
        }
        if (state.status() == MarketMatchingStatus.AUCTION) {
            if (orderType == MatchingOrderType.MARKET || orderType == MatchingOrderType.POST_ONLY) {
                throw new MatchingValidationException("market and post_only orders not allowed during auction");
            }
        }

        String requestHash = MatchingHash.submissionHash(
            command.orderId(),
            marketSymbol,
            side,
            orderType,
            command.quantity(),
            effectiveLimitPrice(orderType, side, command.limitPrice()),
            command.stopPrice()
        );

        var existing = orderRepository.findByIdForUpdate(command.orderId());
        if (existing.isPresent()) {
            if (!existing.get().samePayload(requestHash)) {
                throw new MatchingValidationException("duplicate order submission payload differs");
            }
            return;
        }

        switch (orderType) {
            case LIMIT     -> submitLimit(command, marketSymbol, side, timeInForce, requestHash);
            case MARKET    -> submitMarket(command, marketSymbol, side, requestHash);
            case POST_ONLY -> submitPostOnly(command, marketSymbol, side, timeInForce, requestHash);
            case STOP_LIMIT -> submitStop(command, marketSymbol, side, timeInForce, requestHash);
        }
    }

    // ---- LIMIT ---------------------------------------------------------------

    private void submitLimit(
        MatchingCommandPort.SubmitOrderCommand command,
        String marketSymbol,
        MatchingOrderSide side,
        String timeInForce,
        String requestHash
    ) {
        BookOrder taker = acceptActive(command, marketSymbol, side, MatchingOrderType.LIMIT,
            command.limitPrice(), timeInForce, requestHash);
        if (FOK.equals(timeInForce) && !canFillCompletely(taker)) {
            reject(taker, "fill-or-kill order cannot be filled in full");
            return;
        }
        executeTaker(taker);
    }

    // ---- MARKET --------------------------------------------------------------

    /**
     * MARKET orders sweep the book up to their protection price:
     * <ul>
     *   <li>BUY  — the limit price supplied by trading, which is the price its quote funds were
     *       reserved at. Fills can therefore never consume more than the reservation.</li>
     *   <li>SELL — an optional floor price; without one any bid is acceptable.</li>
     * </ul>
     * Any unfilled remainder is cancelled immediately (IOC).
     */
    private void submitMarket(
        MatchingCommandPort.SubmitOrderCommand command,
        String marketSymbol,
        MatchingOrderSide side,
        String requestHash
    ) {
        BigDecimal protectionPrice = effectiveLimitPrice(MatchingOrderType.MARKET, side, command.limitPrice());
        BookOrder taker = acceptActive(command, marketSymbol, side, MatchingOrderType.MARKET,
            protectionPrice, IOC, requestHash);
        executeTaker(taker);
    }

    // ---- POST_ONLY -----------------------------------------------------------

    /**
     * POST_ONLY orders are rejected by the matching engine if they would immediately cross any
     * resting order — guaranteeing maker-fee economics for the submitter.
     * If the order does not cross it rests on the book like a normal LIMIT order.
     */
    private void submitPostOnly(
        MatchingCommandPort.SubmitOrderCommand command,
        String marketSymbol,
        MatchingOrderSide side,
        String timeInForce,
        String requestHash
    ) {
        long acceptedSequence = sequenceService.next(marketSymbol);
        BookOrder taker = BookOrder.accept(
            command.orderId(), requestHash, marketSymbol, side,
            MatchingOrderType.POST_ONLY, command.quantity(), command.limitPrice(),
            timeInForce, command.ownerId(), acceptedSequence, clock.instant()
        );

        // Check whether this order would immediately cross any resting order
        List<BookOrder> oppositeOrders = orderRepository.findMatchableForUpdate(marketSymbol, opposite(side));
        boolean wouldCross = oppositeOrders.stream().anyMatch(taker::crosses);

        orderRepository.save(taker);
        recordState(marketSymbol, acceptedSequence);
        eventPublisher.orderAccepted(new MatchingEventPort.OrderAcceptedEvent(
            taker.orderId(), marketSymbol, acceptedSequence, taker.lastOrderOffset()));

        if (wouldCross) {
            reject(taker, "post-only order would cross resting order");
        }
        // If it doesn't cross it rests on the book — no further action needed
    }

    // ---- STOP_LIMIT ----------------------------------------------------------

    /**
     * STOP_LIMIT orders rest as STOP_PENDING until a fill at or beyond the stop price triggers them.
     * After {@link #triggerStops(String, BigDecimal)} releases them, they become normal LIMIT orders.
     */
    private void submitStop(
        MatchingCommandPort.SubmitOrderCommand command,
        String marketSymbol,
        MatchingOrderSide side,
        String timeInForce,
        String requestHash
    ) {
        long acceptedSequence = sequenceService.next(marketSymbol);
        BookOrder stopOrder = BookOrder.acceptStop(
            command.orderId(), requestHash, marketSymbol, side,
            command.quantity(), command.limitPrice(), command.stopPrice(),
            timeInForce, command.ownerId(), acceptedSequence, clock.instant()
        );
        orderRepository.save(stopOrder);
        recordState(marketSymbol, acceptedSequence);
        eventPublisher.orderAccepted(new MatchingEventPort.OrderAcceptedEvent(
            stopOrder.orderId(), marketSymbol, acceptedSequence, stopOrder.lastOrderOffset()));
    }

    // ---- Taker lifecycle -----------------------------------------------------

    private BookOrder acceptActive(
        MatchingCommandPort.SubmitOrderCommand command,
        String marketSymbol,
        MatchingOrderSide side,
        MatchingOrderType orderType,
        BigDecimal limitPrice,
        String timeInForce,
        String requestHash
    ) {
        long acceptedSequence = sequenceService.next(marketSymbol);
        BookOrder taker = BookOrder.accept(
            command.orderId(), requestHash, marketSymbol, side,
            orderType, command.quantity(), limitPrice,
            timeInForce, command.ownerId(), acceptedSequence, clock.instant()
        );
        orderRepository.save(taker);
        recordState(marketSymbol, acceptedSequence);
        eventPublisher.orderAccepted(new MatchingEventPort.OrderAcceptedEvent(
            taker.orderId(), marketSymbol, acceptedSequence, taker.lastOrderOffset()));
        return taker;
    }

    /**
     * Matches an accepted taker, applies its time in force (or self-trade prevention) to whatever
     * remains, then releases any stop orders its trades triggered.
     */
    private void executeTaker(BookOrder taker) {
        MatchResult result = match(taker);
        boolean cancelRemainder = result.selfTradePrevented()
            || taker.orderType() == MatchingOrderType.MARKET
            || IOC.equals(taker.timeInForce())
            || FOK.equals(taker.timeInForce());
        if (cancelRemainder && taker.matchable()) {
            cancel(taker);
        }
        if (result.traded()) {
            triggerStops(taker.marketSymbol(), result.highestPrice());
            if (result.lowestPrice().compareTo(result.highestPrice()) != 0) {
                triggerStops(taker.marketSymbol(), result.lowestPrice());
            }
        }
    }

    /**
     * True when crossing resting orders from other users can absorb the taker's whole remaining
     * quantity. Liquidity behind one of the taker's own orders does not count, because self-trade
     * prevention stops the sweep there.
     */
    private boolean canFillCompletely(BookOrder taker) {
        if (currentStatus(taker.marketSymbol()) == MarketMatchingStatus.AUCTION) {
            return false;
        }
        List<BookOrder> oppositeOrders = orderRepository.findMatchableForUpdate(taker.marketSymbol(), opposite(taker.side()));
        OrderBook orderBook = bookFor(taker, oppositeOrders);
        BigDecimal available = BigDecimal.ZERO;
        for (BookOrder maker : orderBook.candidatesFor(taker)) {
            if (!taker.crosses(maker) || taker.sameOwnerAs(maker)) {
                break;
            }
            available = available.add(maker.remainingQuantity());
            if (available.compareTo(taker.remainingQuantity()) >= 0) {
                return true;
            }
        }
        return false;
    }

    private void cancel(BookOrder order) {
        long cancelSequence = sequenceService.next(order.marketSymbol());
        long cancelOffset = order.cancel(clock.instant());
        orderRepository.save(order);
        recordState(order.marketSymbol(), cancelSequence);
        eventPublisher.orderCancelled(new MatchingEventPort.OrderCancelledEvent(
            order.orderId(), order.marketSymbol(), cancelSequence, cancelOffset, true));
    }

    private void reject(BookOrder order, String reason) {
        long rejectSequence = sequenceService.next(order.marketSymbol());
        long rejectOffset = order.reject(clock.instant());
        orderRepository.save(order);
        recordState(order.marketSymbol(), rejectSequence);
        eventPublisher.orderRejected(new MatchingEventPort.OrderRejectedEvent(
            order.orderId(), order.marketSymbol(), reason, rejectSequence, rejectOffset));
    }

    // ---- Core matching loop --------------------------------------------------

    /**
     * Sweeps the opposite side of the book filling as many orders as possible.
     *
     * <p><b>Matching algorithm: Price-Time (FIFO).</b> The {@link OrderBook} sorts
     * candidates by best price first, then by earliest {@code receivedSequence}.
     * The maker always sets the execution price. See {@link OrderBook} class Javadoc
     * for the full rationale and future extensibility notes regarding pro-rata.
     *
     * @param taker the incoming order (already persisted and accepted)
     * @return the price range traded and whether self-trade prevention stopped the sweep
     */
    private MatchResult match(BookOrder taker) {
        if (currentStatus(taker.marketSymbol()) == MarketMatchingStatus.AUCTION) {
            return MatchResult.NONE;
        }

        List<BookOrder> oppositeOrders = orderRepository.findMatchableForUpdate(taker.marketSymbol(), opposite(taker.side()));
        OrderBook orderBook = bookFor(taker, oppositeOrders);

        BigDecimal highest = null;
        BigDecimal lowest = null;
        for (BookOrder maker : orderBook.candidatesFor(taker)) {
            if (!taker.matchable()) {
                break;
            }
            if (!maker.matchable()) {
                continue;
            }
            if (!taker.crosses(maker)) {
                break;
            }
            if (taker.sameOwnerAs(maker)) {
                return new MatchResult(highest, lowest, true);
            }
            BigDecimal fillQuantity = taker.remainingQuantity().min(maker.remainingQuantity()).stripTrailingZeros();
            BigDecimal executionPrice = maker.limitPrice(); // price-time priority: maker sets the price
            long executionSequence = sequenceService.next(taker.marketSymbol());

            BookOrder buyer  = taker.side() == MatchingOrderSide.BUY ? taker : maker;
            BookOrder seller = taker.side() == MatchingOrderSide.SELL ? taker : maker;
            long makerOffset = maker.fill(fillQuantity, clock.instant());
            long takerOffset = taker.fill(fillQuantity, clock.instant());
            long buyerOffset  = buyer.orderId().equals(maker.orderId())  ? makerOffset : takerOffset;
            long sellerOffset = seller.orderId().equals(maker.orderId()) ? makerOffset : takerOffset;

            Execution execution = Execution.create(
                taker.marketSymbol(),
                buyer.orderId(), seller.orderId(),
                maker.orderId(), taker.orderId(),
                fillQuantity, executionPrice,
                executionSequence, buyerOffset, sellerOffset,
                clock.instant()
            );
            orderRepository.save(maker);
            orderRepository.save(taker);
            executionRepository.save(execution);
            recordState(taker.marketSymbol(), executionSequence);
            eventPublisher.executionCreated(new MatchingEventPort.ExecutionCreatedEvent(
                execution.executionId(), execution.matchId(), taker.marketSymbol(),
                execution.buyerOrderId(), execution.sellerOrderId(),
                execution.makerOrderId(), execution.takerOrderId(),
                execution.quantity(), execution.price(),
                execution.sequenceNumber(),
                execution.buyerOrderOffset(), execution.sellerOrderOffset()
            ));

            highest = highest == null || executionPrice.compareTo(highest) > 0 ? executionPrice : highest;
            lowest = lowest == null || executionPrice.compareTo(lowest) < 0 ? executionPrice : lowest;
        }
        return new MatchResult(highest, lowest, false);
    }

    /**
     * Finds all STOP_LIMIT orders triggered by {@code lastTradePrice}, releases them into the
     * active book, and immediately runs each one as a taker.
     *
     * <p>Each release is announced with an accepted event carrying the release offset, which moves
     * the trading order from STOP_PENDING to OPEN. Released stops may themselves trigger further
     * stops (cascading), bounded by the size of the STOP_PENDING set.
     */
    private void triggerStops(String marketSymbol, BigDecimal lastTradePrice) {
        List<BookOrder> triggered = orderRepository.findTriggeredStops(marketSymbol, lastTradePrice);
        for (BookOrder stop : triggered) {
            if (stop.status() != MatchingOrderStatus.STOP_PENDING) {
                continue; // already released by an earlier cascade
            }
            long releaseSequence = sequenceService.next(marketSymbol);
            long releaseOffset = stop.release(clock.instant());
            orderRepository.save(stop);
            recordState(marketSymbol, releaseSequence);
            eventPublisher.orderAccepted(new MatchingEventPort.OrderAcceptedEvent(
                stop.orderId(), marketSymbol, releaseSequence, releaseOffset));
            if (FOK.equals(stop.timeInForce()) && !canFillCompletely(stop)) {
                reject(stop, "fill-or-kill order cannot be filled in full");
                continue;
            }
            executeTaker(stop);
        }
    }

    private record MatchResult(BigDecimal highestPrice, BigDecimal lowestPrice, boolean selfTradePrevented) {
        static final MatchResult NONE = new MatchResult(null, null, false);

        boolean traded() {
            return highestPrice != null;
        }
    }

    // ---- Helpers -------------------------------------------------------------

    /**
     * Single-price auction uncross used when a halted market reopens: every crossing bid and ask
     * trades at the equilibrium price that maximises executable volume. Orders from the same user
     * are never matched against each other.
     */
    @Transactional
    public void uncross(String marketSymbol) {
        String market = MatchingText.market(marketSymbol);
        lockService.lockMarket(market);
        List<BookOrder> bids = orderRepository.findMatchableForUpdate(market, MatchingOrderSide.BUY).stream()
            .filter(BookOrder::matchable)
            .sorted(java.util.Comparator.comparing(BookOrder::limitPrice).reversed()
                .thenComparingLong(BookOrder::receivedSequence))
            .toList();
        List<BookOrder> asks = orderRepository.findMatchableForUpdate(market, MatchingOrderSide.SELL).stream()
            .filter(BookOrder::matchable)
            .sorted(java.util.Comparator.comparing(BookOrder::limitPrice)
                .thenComparingLong(BookOrder::receivedSequence))
            .toList();

        BigDecimal equilibriumPrice = calculateEquilibriumPrice(bids, asks);
        if (equilibriumPrice == null) {
            return; // No overlapping orders
        }

        for (BookOrder bid : bids) {
            if (bid.limitPrice().compareTo(equilibriumPrice) < 0) {
                break;
            }
            for (BookOrder ask : asks) {
                if (!bid.matchable()) {
                    break;
                }
                if (ask.limitPrice().compareTo(equilibriumPrice) > 0) {
                    break;
                }
                if (!ask.matchable() || bid.sameOwnerAs(ask)) {
                    continue;
                }

                BigDecimal fillQuantity = bid.remainingQuantity().min(ask.remainingQuantity()).stripTrailingZeros();
                long executionSequence = sequenceService.next(market);
                long bidOffset = bid.fill(fillQuantity, clock.instant());
                long askOffset = ask.fill(fillQuantity, clock.instant());

                Execution execution = Execution.create(
                    market,
                    bid.orderId(), ask.orderId(),
                    bid.orderId(), ask.orderId(), // auction fills: the earlier bid is recorded as maker
                    fillQuantity, equilibriumPrice,
                    executionSequence, bidOffset, askOffset,
                    clock.instant()
                );

                orderRepository.save(bid);
                orderRepository.save(ask);
                executionRepository.save(execution);
                recordState(market, executionSequence);

                eventPublisher.executionCreated(new MatchingEventPort.ExecutionCreatedEvent(
                    execution.executionId(), execution.matchId(), market,
                    execution.buyerOrderId(), execution.sellerOrderId(),
                    execution.makerOrderId(), execution.takerOrderId(),
                    execution.quantity(), execution.price(),
                    execution.sequenceNumber(),
                    execution.buyerOrderOffset(), execution.sellerOrderOffset()
                ));
            }
        }
    }

    private BigDecimal calculateEquilibriumPrice(List<BookOrder> bids, List<BookOrder> asks) {
        java.util.Set<BigDecimal> candidatePrices = new java.util.HashSet<>();
        bids.forEach(b -> candidatePrices.add(b.limitPrice()));
        asks.forEach(a -> candidatePrices.add(a.limitPrice()));

        BigDecimal bestPrice = null;
        BigDecimal maxVolume = BigDecimal.ZERO;

        for (BigDecimal price : candidatePrices) {
            BigDecimal bidVol = bids.stream()
                .filter(b -> b.limitPrice().compareTo(price) >= 0)
                .map(BookOrder::remainingQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal askVol = asks.stream()
                .filter(a -> a.limitPrice().compareTo(price) <= 0)
                .map(BookOrder::remainingQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

            BigDecimal executableVolume = bidVol.min(askVol);

            if (executableVolume.compareTo(BigDecimal.ZERO) > 0) {
                if (executableVolume.compareTo(maxVolume) > 0) {
                    maxVolume = executableVolume;
                    bestPrice = price;
                } else if (executableVolume.compareTo(maxVolume) == 0 && bestPrice != null) {
                    // Tie-breaker: pick the higher price for simplicity
                    if (price.compareTo(bestPrice) > 0) {
                        bestPrice = price;
                    }
                }
            }
        }

        return bestPrice;
    }

    private void recordState(String marketSymbol, long sequence) {
        MarketMatchingState state = stateRepository.findById(marketSymbol)
            .orElseGet(() -> MarketMatchingState.start(marketSymbol, clock.instant()));
        if (state.status() == MarketMatchingStatus.HALTED) {
            throw new MatchingValidationException("market matching is halted");
        }
        state.record(sequence, clock.instant());
        stateRepository.save(state);
    }

    private MarketMatchingStatus currentStatus(String marketSymbol) {
        return stateRepository.findById(marketSymbol)
            .map(MarketMatchingState::status)
            .orElse(MarketMatchingStatus.ACTIVE);
    }

    private static OrderBook bookFor(BookOrder taker, List<BookOrder> oppositeOrders) {
        return new OrderBook(
            taker.marketSymbol(),
            taker.side() == MatchingOrderSide.BUY ? List.of(taker) : oppositeOrders,
            taker.side() == MatchingOrderSide.SELL ? List.of(taker) : oppositeOrders
        );
    }

    private static MatchingOrderSide opposite(MatchingOrderSide side) {
        return side == MatchingOrderSide.BUY ? MatchingOrderSide.SELL : MatchingOrderSide.BUY;
    }

    private static String normalizeTimeInForce(MatchingOrderType orderType, String timeInForce) {
        if (orderType == MatchingOrderType.MARKET) {
            return IOC;
        }
        if (timeInForce == null || timeInForce.isBlank()) {
            return GTC;
        }
        String normalized = timeInForce.trim().toUpperCase(java.util.Locale.ROOT);
        return switch (normalized) {
            case "GTC", "IOC", "FOK", "DAY" -> normalized;
            default -> throw new MatchingValidationException("unsupported time in force: " + timeInForce);
        };
    }

    private static void validateTypeAndPrice(
        MatchingOrderType orderType,
        MatchingOrderSide side,
        String timeInForce,
        MatchingCommandPort.SubmitOrderCommand command
    ) {
        switch (orderType) {
            case LIMIT -> {
                if (command.limitPrice() == null) {
                    throw new MatchingValidationException("limit order requires a limit price");
                }
            }
            case POST_ONLY -> {
                if (command.limitPrice() == null) {
                    throw new MatchingValidationException("post_only order requires a limit price");
                }
                if (IOC.equals(timeInForce) || FOK.equals(timeInForce)) {
                    throw new MatchingValidationException("post-only orders cannot use IOC or FOK time-in-force");
                }
            }
            case MARKET -> {
                if (side == MatchingOrderSide.BUY && command.limitPrice() == null) {
                    throw new MatchingValidationException("market buy order requires a protection price");
                }
            }
            case STOP_LIMIT -> {
                if (command.limitPrice() == null) {
                    throw new MatchingValidationException("stop-limit order requires a limit price");
                }
                if (command.stopPrice() == null) {
                    throw new MatchingValidationException("stop-limit order requires a stop price");
                }
            }
        }
    }

    /**
     * Returns the price the engine stores (and hashes) for the order. MARKET BUY orders use the
     * protection price supplied by trading; MARKET SELL orders without a floor use the lowest
     * representable price so they accept any bid.
     */
    private static BigDecimal effectiveLimitPrice(MatchingOrderType orderType, MatchingOrderSide side, BigDecimal limitPrice) {
        if (orderType == MatchingOrderType.MARKET && limitPrice == null && side == MatchingOrderSide.SELL) {
            return MARKET_SELL_FLOOR;
        }
        return limitPrice;
    }
}
