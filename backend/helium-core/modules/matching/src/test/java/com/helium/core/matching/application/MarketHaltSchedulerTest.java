package com.helium.core.matching.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.helium.core.matching.domain.MarketMatchingState;
import com.helium.core.matching.infrastructure.MarketMatchingStateRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class MarketHaltSchedulerTest {
    private final Instant start = Instant.parse("2026-01-01T00:00:00Z");
    private final MarketMatchingStateRepository repository = mock(MarketMatchingStateRepository.class);
    private final MarketStateControlService control = mock(MarketStateControlService.class);

    @Test
    void automaticHaltMovesToAuctionAfterHaltDurationEvenWhileSequencesAdvance() {
        MarketMatchingState state = MarketMatchingState.start("BTC-USD", start);
        state.halt(start);
        when(repository.findByStatusIn(any())).thenReturn(List.of(state));

        scheduler(start.plusSeconds(6 * 60)).processHaltedMarkets();

        verify(control).startAuction(new MatchingCommandPort.StartAuctionCommand("BTC-USD"));
    }

    @Test
    void auctionUsesStatusChangeTimeNotLastSequenceTime() {
        MarketMatchingState state = MarketMatchingState.start("BTC-USD", start);
        state.startAuction(start);
        // An order accepted during the auction moves updatedAt but not the status change time.
        state.record(5, start.plusSeconds(4 * 60));
        when(repository.findByStatusIn(any())).thenReturn(List.of(state));

        scheduler(start.plusSeconds(5 * 60)).processHaltedMarkets();

        verify(control).uncrossAndResume(new MatchingCommandPort.ResumeMarketCommand("BTC-USD"));
    }

    @Test
    void administratorHaltIsNeverAutoResumed() {
        MarketMatchingState state = MarketMatchingState.start("BTC-USD", start);
        state.haltManually(start);
        when(repository.findByStatusIn(any())).thenReturn(List.of(state));

        scheduler(start.plusSeconds(60 * 60)).processHaltedMarkets();

        verify(control, never()).startAuction(any());
        verify(control, never()).uncrossAndResume(any());
    }

    private MarketHaltScheduler scheduler(Instant now) {
        return new MarketHaltScheduler(repository, control, Clock.fixed(now, ZoneOffset.UTC), 5, 5);
    }
}
