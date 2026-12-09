package com.helium.core.matching.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.helium.core.matching.domain.BookOrder;
import com.helium.core.matching.domain.Execution;
import com.helium.core.matching.domain.MatchingOrderSide;
import com.helium.core.matching.domain.MatchingOrderStatus;
import com.helium.core.matching.domain.MatchingOrderType;
import com.helium.core.matching.domain.MatchingValidationException;
import com.helium.core.matching.infrastructure.BookOrderRepository;
import com.helium.core.matching.infrastructure.ExecutionRepository;
import com.helium.core.matching.infrastructure.MarketMatchingStateRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class SubmitOrderServiceTest {
    private final BookOrderRepository orderRepository = mock(BookOrderRepository.class);
    private final ExecutionRepository executionRepository = mock(ExecutionRepository.class);
    private final MarketMatchingStateRepository stateRepository = mock(MarketMatchingStateRepository.class);
    private final MatchingSequenceService sequenceService = mock(MatchingSequenceService.class);
    private final MatchingAdvisoryLockService lockService = mock(MatchingAdvisoryLockService.class);
    private final MatchingEventPublisher eventPublisher = mock(MatchingEventPublisher.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final SubmitOrderService service = new SubmitOrderService(
        orderRepository,
        executionRepository,
        stateRepository,
        sequenceService,
        lockService,
        eventPublisher,
        clock
    );

    @Test
    void matchesAgainstBestPriceThenOldestTime() {
        UUID takerId = UUID.randomUUID();
        BookOrder worseAsk = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "101.00", 2);
        BookOrder bestAsk = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 1);
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(worseAsk, bestAsk));
        when(sequenceService.next("BTC-USD")).thenReturn(3L, 4L);

        service.submit(limit(takerId, "BUY", "1.0", "101.00"));

        ArgumentCaptor<Execution> execution = ArgumentCaptor.forClass(Execution.class);
        verify(executionRepository).save(execution.capture());
        assertThat(execution.getValue().sellerOrderId()).isEqualTo(bestAsk.orderId());
        assertThat(execution.getValue().price()).isEqualByComparingTo("100.00");
        assertThat(execution.getValue().makerOrderId()).isEqualTo(bestAsk.orderId());
        assertThat(execution.getValue().takerOrderId()).isEqualTo(takerId);
    }

    @Test
    void marketOrderSweepsBestPriceAndCancelsUnfilledRemainder() {
        UUID takerId = UUID.randomUUID();
        BookOrder ask = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 1);
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(ask));
        when(sequenceService.next("BTC-USD")).thenReturn(2L, 3L, 4L);

        service.submit(market(takerId, "BUY", "2.0", "110.00"));

        ArgumentCaptor<Execution> execution = ArgumentCaptor.forClass(Execution.class);
        verify(executionRepository).save(execution.capture());
        assertThat(execution.getValue().quantity()).isEqualByComparingTo("1.0");

        ArgumentCaptor<MatchingEventPort.OrderCancelledEvent> cancelled = ArgumentCaptor.forClass(MatchingEventPort.OrderCancelledEvent.class);
        verify(eventPublisher).orderCancelled(cancelled.capture());
        assertThat(cancelled.getValue().engineInitiated()).isTrue();
    }

    @Test
    void marketBuyNeverFillsAboveItsReservationProtectionPrice() {
        UUID takerId = UUID.randomUUID();
        BookOrder cheapAsk = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 1);
        BookOrder expensiveAsk = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "150.00", 2);
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(cheapAsk, expensiveAsk));
        when(sequenceService.next("BTC-USD")).thenReturn(3L, 4L, 5L);

        // Funds were reserved for 2.0 @ 120; the 150 ask must not be swept.
        service.submit(market(takerId, "BUY", "2.0", "120.00"));

        ArgumentCaptor<Execution> execution = ArgumentCaptor.forClass(Execution.class);
        verify(executionRepository).save(execution.capture());
        assertThat(execution.getValue().price()).isEqualByComparingTo("100.00");
        assertThat(execution.getValue().quantity()).isEqualByComparingTo("1.0");
        assertThat(expensiveAsk.remainingQuantity()).isEqualByComparingTo("1.0");
        verify(eventPublisher).orderCancelled(any());
    }

    @Test
    void marketBuyWithoutProtectionPriceIsRefused() {
        UUID takerId = UUID.randomUUID();

        assertThatThrownBy(() -> service.submit(market(takerId, "BUY", "1.0", null)))
            .isInstanceOf(MatchingValidationException.class)
            .hasMessageContaining("protection price");
        verify(orderRepository, never()).save(any());
    }

    @Test
    void marketSellWithoutFloorHitsAnyBid() {
        UUID takerId = UUID.randomUUID();
        BookOrder bid = resting(UUID.randomUUID(), MatchingOrderSide.BUY, "0.01", 1);
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.BUY)).thenReturn(List.of(bid));
        when(sequenceService.next("BTC-USD")).thenReturn(2L, 3L);

        service.submit(market(takerId, "SELL", "1.0", null));

        ArgumentCaptor<Execution> execution = ArgumentCaptor.forClass(Execution.class);
        verify(executionRepository).save(execution.capture());
        assertThat(execution.getValue().price()).isEqualByComparingTo("0.01");
        verify(eventPublisher, never()).orderCancelled(any());
    }

    @Test
    void limitIocCancelsUnfilledRemainder() {
        UUID takerId = UUID.randomUUID();
        BookOrder ask = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 1);
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(ask));
        when(sequenceService.next("BTC-USD")).thenReturn(2L, 3L, 4L);

        service.submit(limit(takerId, "BUY", "3.0", "100.00", "IOC"));

        verify(executionRepository).save(any());
        ArgumentCaptor<BookOrder> saved = ArgumentCaptor.forClass(BookOrder.class);
        verify(orderRepository, org.mockito.Mockito.atLeastOnce()).save(saved.capture());
        BookOrder taker = saved.getAllValues().stream().filter(order -> order.orderId().equals(takerId)).reduce((a, b) -> b).orElseThrow();
        assertThat(taker.status()).isEqualTo(MatchingOrderStatus.CANCELLED);
        assertThat(taker.remainingQuantity()).isEqualByComparingTo("2.0");
        verify(eventPublisher).orderCancelled(any());
    }

    @Test
    void limitGtcRemainderRestsOnBook() {
        UUID takerId = UUID.randomUUID();
        BookOrder ask = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 1);
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(ask));
        when(sequenceService.next("BTC-USD")).thenReturn(2L, 3L);

        service.submit(limit(takerId, "BUY", "3.0", "100.00", "GTC"));

        verify(eventPublisher, never()).orderCancelled(any());
    }

    @Test
    void fillOrKillIsRejectedWhenBookCannotFillItInFull() {
        UUID takerId = UUID.randomUUID();
        BookOrder ask = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 1);
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(ask));
        when(sequenceService.next("BTC-USD")).thenReturn(2L, 3L);

        service.submit(limit(takerId, "BUY", "2.0", "100.00", "FOK"));

        verify(executionRepository, never()).save(any());
        ArgumentCaptor<MatchingEventPort.OrderRejectedEvent> rejected = ArgumentCaptor.forClass(MatchingEventPort.OrderRejectedEvent.class);
        verify(eventPublisher).orderRejected(rejected.capture());
        assertThat(rejected.getValue().reason()).contains("fill-or-kill");
        assertThat(ask.remainingQuantity()).isEqualByComparingTo("1.0");
    }

    @Test
    void fillOrKillFillsCompletelyAcrossLevels() {
        UUID takerId = UUID.randomUUID();
        BookOrder first = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 1);
        BookOrder second = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "101.00", 2);
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(first, second));
        when(sequenceService.next("BTC-USD")).thenReturn(3L, 4L, 5L);

        service.submit(limit(takerId, "BUY", "2.0", "101.00", "FOK"));

        verify(executionRepository, org.mockito.Mockito.times(2)).save(any());
        verify(eventPublisher, never()).orderRejected(any());
        verify(eventPublisher, never()).orderCancelled(any());
    }

    @Test
    void fillOrKillDoesNotCountLiquidityBehindOwnOrder() {
        UUID owner = UUID.randomUUID();
        UUID takerId = UUID.randomUUID();
        BookOrder ownAsk = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 1, owner);
        BookOrder otherAsk = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 2, UUID.randomUUID());
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(ownAsk, otherAsk));
        when(sequenceService.next("BTC-USD")).thenReturn(3L, 4L);

        service.submit(owned(limit(takerId, "BUY", "1.0", "100.00", "FOK"), owner));

        verify(executionRepository, never()).save(any());
        verify(eventPublisher).orderRejected(any());
    }

    @Test
    void selfTradePreventionCancelsTakerInsteadOfMatchingOwnRestingOrder() {
        UUID owner = UUID.randomUUID();
        UUID takerId = UUID.randomUUID();
        BookOrder ownAsk = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 1, owner);
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(ownAsk));
        when(sequenceService.next("BTC-USD")).thenReturn(2L, 3L);

        service.submit(owned(limit(takerId, "BUY", "1.0", "100.00", "GTC"), owner));

        verify(executionRepository, never()).save(any());
        assertThat(ownAsk.status()).isEqualTo(MatchingOrderStatus.ACTIVE);
        ArgumentCaptor<MatchingEventPort.OrderCancelledEvent> cancelled = ArgumentCaptor.forClass(MatchingEventPort.OrderCancelledEvent.class);
        verify(eventPublisher).orderCancelled(cancelled.capture());
        assertThat(cancelled.getValue().orderId()).isEqualTo(takerId);
        assertThat(cancelled.getValue().engineInitiated()).isTrue();
    }

    @Test
    void selfTradePreventionKeepsFillsAgainstOtherUsersBeforeOwnOrder() {
        UUID owner = UUID.randomUUID();
        UUID takerId = UUID.randomUUID();
        BookOrder otherAsk = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "99.00", 1, UUID.randomUUID());
        BookOrder ownAsk = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 2, owner);
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(otherAsk, ownAsk));
        when(sequenceService.next("BTC-USD")).thenReturn(3L, 4L, 5L);

        service.submit(owned(limit(takerId, "BUY", "2.0", "100.00", "GTC"), owner));

        ArgumentCaptor<Execution> execution = ArgumentCaptor.forClass(Execution.class);
        verify(executionRepository).save(execution.capture());
        assertThat(execution.getValue().sellerOrderId()).isEqualTo(otherAsk.orderId());
        assertThat(ownAsk.remainingQuantity()).isEqualByComparingTo("1.0");
        verify(eventPublisher).orderCancelled(any());
    }

    @Test
    void ordersWithoutKnownOwnerStillMatch() {
        UUID takerId = UUID.randomUUID();
        BookOrder legacyAsk = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 1);
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(legacyAsk));
        when(sequenceService.next("BTC-USD")).thenReturn(2L, 3L);

        service.submit(owned(limit(takerId, "BUY", "1.0", "100.00", "GTC"), UUID.randomUUID()));

        verify(executionRepository).save(any());
    }

    @Test
    void triggeredStopIsAnnouncedAsAcceptedAfterTakerFinishes() {
        UUID takerId = UUID.randomUUID();
        BookOrder ask = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 1);
        BookOrder stop = BookOrder.acceptStop(UUID.randomUUID(), "0".repeat(64), "BTC-USD", MatchingOrderSide.BUY,
            new BigDecimal("1.0"), new BigDecimal("105.00"), new BigDecimal("100.00"), "GTC", UUID.randomUUID(), 2, clock.instant());
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(ask));
        when(orderRepository.findTriggeredStops(eq("BTC-USD"), any())).thenReturn(List.of(stop), List.of());
        when(sequenceService.next("BTC-USD")).thenReturn(3L, 4L, 5L, 6L);

        service.submit(limit(takerId, "BUY", "1.0", "100.00", "GTC"));

        ArgumentCaptor<MatchingEventPort.OrderAcceptedEvent> accepted = ArgumentCaptor.forClass(MatchingEventPort.OrderAcceptedEvent.class);
        verify(eventPublisher, org.mockito.Mockito.times(2)).orderAccepted(accepted.capture());
        assertThat(accepted.getAllValues().get(1).orderId()).isEqualTo(stop.orderId());
        assertThat(accepted.getAllValues().get(1).orderOffset()).isEqualTo(2);
        assertThat(stop.status()).isEqualTo(MatchingOrderStatus.ACTIVE);
    }

    @Test
    void postOnlyOrderIsRejectedWhenItWouldCross() {
        UUID takerId = UUID.randomUUID();
        BookOrder ask = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 1);
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(ask));
        when(sequenceService.next("BTC-USD")).thenReturn(2L, 3L);

        service.submit(postOnly(takerId, "BUY", "1.0", "100.00"));

        verify(executionRepository, never()).save(any());
        verify(eventPublisher).orderRejected(any());
    }

    @Test
    void postOnlyOrderRestsWhenItDoesNotCross() {
        UUID takerId = UUID.randomUUID();
        BookOrder ask = resting(UUID.randomUUID(), MatchingOrderSide.SELL, "100.00", 1);
        when(orderRepository.findByIdForUpdate(takerId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of(ask));
        when(sequenceService.next("BTC-USD")).thenReturn(2L);

        service.submit(postOnly(takerId, "BUY", "1.0", "99.00"));

        verify(executionRepository, never()).save(any());
        verify(eventPublisher, never()).orderRejected(any());
        verify(eventPublisher).orderAccepted(any());
    }

    @Test
    void stopLimitOrderRestsInStopPendingStatusUntilTriggered() {
        UUID stopOrderId = UUID.randomUUID();
        when(orderRepository.findByIdForUpdate(stopOrderId)).thenReturn(Optional.empty());
        when(sequenceService.next("BTC-USD")).thenReturn(1L);

        service.submit(stopLimit(stopOrderId, "SELL", "1.0", "95.00", "96.00"));

        ArgumentCaptor<BookOrder> savedOrders = ArgumentCaptor.forClass(BookOrder.class);
        verify(orderRepository).save(savedOrders.capture());
        assertThat(savedOrders.getValue().status()).isEqualTo(MatchingOrderStatus.STOP_PENDING);
        assertThat(savedOrders.getValue().stopPrice()).isEqualByComparingTo("96.00");
    }

    @Test
    void duplicateSubmissionWithSamePayloadIsSafeReplay() {
        UUID orderId = UUID.randomUUID();
        String hash = MatchingHash.submissionHash(orderId, "BTC-USD", MatchingOrderSide.BUY, MatchingOrderType.LIMIT, new BigDecimal("1.0"), new BigDecimal("100.00"), null);
        BookOrder existing = BookOrder.accept(orderId, hash, "BTC-USD", MatchingOrderSide.BUY, MatchingOrderType.LIMIT, new BigDecimal("1.0"), new BigDecimal("100.00"), 1, clock.instant());
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(existing));

        service.submit(limit(orderId, "BUY", "1.0", "100.00"));

        verify(executionRepository, never()).save(any());
        verify(eventPublisher, never()).orderAccepted(any());
    }

    @Test
    void duplicateSubmissionWithDifferentPayloadFailsClosed() {
        UUID orderId = UUID.randomUUID();
        String hash = MatchingHash.submissionHash(orderId, "BTC-USD", MatchingOrderSide.BUY, MatchingOrderType.LIMIT, new BigDecimal("1.0"), new BigDecimal("100.00"), null);
        BookOrder existing = BookOrder.accept(orderId, hash, "BTC-USD", MatchingOrderSide.BUY, MatchingOrderType.LIMIT, new BigDecimal("1.0"), new BigDecimal("100.00"), 1, clock.instant());
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.submit(limit(orderId, "BUY", "2.0", "100.00")))
            .isInstanceOf(MatchingValidationException.class)
            .hasMessageContaining("payload differs");
    }

    @Test
    void locksMarketBeforeReadingOrWritingBookState() {
        UUID orderId = UUID.randomUUID();
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.empty());
        when(orderRepository.findMatchableForUpdate("BTC-USD", MatchingOrderSide.SELL)).thenReturn(List.of());
        when(sequenceService.next("BTC-USD")).thenReturn(1L);

        service.submit(limit(orderId, "BUY", "1.0", "100.00"));

        InOrder ordered = inOrder(lockService, orderRepository);
        ordered.verify(lockService).lockMarket("BTC-USD");
        ordered.verify(orderRepository).findByIdForUpdate(orderId);
    }

    private static MatchingCommandPort.SubmitOrderCommand limit(UUID orderId, String side, String quantity, String price) {
        return limit(orderId, side, quantity, price, "GTC");
    }

    private static MatchingCommandPort.SubmitOrderCommand limit(UUID orderId, String side, String quantity, String price, String timeInForce) {
        return new MatchingCommandPort.SubmitOrderCommand(
            orderId,
            "BTC-USD",
            side,
            "LIMIT",
            timeInForce,
            new BigDecimal(quantity),
            new BigDecimal(price),
            null
        );
    }

    private static MatchingCommandPort.SubmitOrderCommand owned(MatchingCommandPort.SubmitOrderCommand command, UUID ownerId) {
        return new MatchingCommandPort.SubmitOrderCommand(
            command.orderId(), command.marketSymbol(), command.side(), command.orderType(), command.timeInForce(),
            command.quantity(), command.limitPrice(), command.stopPrice(), ownerId
        );
    }

    private static MatchingCommandPort.SubmitOrderCommand market(UUID orderId, String side, String quantity, String protectionPrice) {
        return new MatchingCommandPort.SubmitOrderCommand(
            orderId,
            "BTC-USD",
            side,
            "MARKET",
            "IOC",
            new BigDecimal(quantity),
            protectionPrice == null ? null : new BigDecimal(protectionPrice),
            null
        );
    }

    private static MatchingCommandPort.SubmitOrderCommand postOnly(UUID orderId, String side, String quantity, String price) {
        return new MatchingCommandPort.SubmitOrderCommand(
            orderId,
            "BTC-USD",
            side,
            "POST_ONLY",
            "GTC",
            new BigDecimal(quantity),
            new BigDecimal(price),
            null
        );
    }

    private static MatchingCommandPort.SubmitOrderCommand stopLimit(UUID orderId, String side, String quantity, String limitPrice, String stopPrice) {
        return new MatchingCommandPort.SubmitOrderCommand(
            orderId,
            "BTC-USD",
            side,
            "STOP_LIMIT",
            "GTC",
            new BigDecimal(quantity),
            new BigDecimal(limitPrice),
            new BigDecimal(stopPrice)
        );
    }

    private BookOrder resting(UUID orderId, MatchingOrderSide side, String price, long sequence) {
        return resting(orderId, side, price, sequence, null);
    }

    private BookOrder resting(UUID orderId, MatchingOrderSide side, String price, long sequence, UUID ownerId) {
        return BookOrder.accept(
            orderId,
            "0".repeat(64),
            "BTC-USD",
            side,
            MatchingOrderType.LIMIT,
            new BigDecimal("1.0"),
            new BigDecimal(price),
            "GTC",
            ownerId,
            sequence,
            clock.instant()
        );
    }
}
