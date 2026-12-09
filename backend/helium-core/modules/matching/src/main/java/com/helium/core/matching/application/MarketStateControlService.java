package com.helium.core.matching.application;

import com.helium.core.matching.domain.MarketMatchingState;
import com.helium.core.matching.domain.MarketMatchingStatus;
import com.helium.core.matching.domain.MatchingText;
import com.helium.core.matching.domain.MatchingValidationException;
import com.helium.core.matching.infrastructure.MarketMatchingStateRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

@Service
public class MarketStateControlService {

    private final MarketMatchingStateRepository stateRepository;
    private final SubmitOrderService submitOrderService;
    private final Clock clock;

    public MarketStateControlService(MarketMatchingStateRepository stateRepository, SubmitOrderService submitOrderService, Clock clock) {
        this.stateRepository = stateRepository;
        this.submitOrderService = submitOrderService;
        this.clock = clock;
    }

    @Transactional
    public void haltMarket(MatchingCommandPort.HaltMarketCommand command) {
        MarketMatchingState state = stateRepository.findById(command.marketSymbol())
            .orElseGet(() -> MarketMatchingState.start(command.marketSymbol(), clock.instant()));
        
        if (command.manual()) {
            state.haltManually(clock.instant());
        } else {
            state.halt(clock.instant());
        }
        stateRepository.save(state);
    }

    /** Current matching status of a market; ACTIVE when the market has never traded. */
    @Transactional(readOnly = true)
    public MarketMatchingStatus status(String marketSymbol) {
        return stateRepository.findById(MatchingText.market(marketSymbol))
            .map(MarketMatchingState::status)
            .orElse(MarketMatchingStatus.ACTIVE);
    }

    /** Status, manual-halt flag and when the status last changed; a never-traded market is ACTIVE. */
    @Transactional(readOnly = true)
    public MarketStateView view(String marketSymbol) {
        String market = MatchingText.market(marketSymbol);
        return stateRepository.findById(market)
            .map(state -> new MarketStateView(market, state.status(), state.manualHalt(), state.statusChangedAt()))
            .orElseGet(() -> new MarketStateView(market, MarketMatchingStatus.ACTIVE, false, null));
    }

    public record MarketStateView(
        String marketSymbol,
        MarketMatchingStatus status,
        boolean manualHalt,
        java.time.Instant statusChangedAt
    ) {}

    @Transactional
    public void startAuction(MatchingCommandPort.StartAuctionCommand command) {
        MarketMatchingState state = stateRepository.findById(command.marketSymbol())
            .orElseThrow(() -> new MatchingValidationException("Market state not found"));
        
        state.startAuction(clock.instant());
        stateRepository.save(state);
    }

    @Transactional
    public void uncrossAndResume(MatchingCommandPort.ResumeMarketCommand command) {
        MarketMatchingState state = stateRepository.findById(command.marketSymbol())
            .orElseThrow(() -> new MatchingValidationException("Market state not found"));
        if (state.status() == MarketMatchingStatus.HALTED) {
            // Reopen through the auction state so resting orders queued during the halt can be
            // uncrossed; recordState refuses to sequence fills while HALTED.
            state.startAuction(clock.instant());
            stateRepository.saveAndFlush(state);
        }

        // Execute the uncrossing algorithm to match resting overlapping orders
        submitOrderService.uncross(command.marketSymbol());
        
        state.resume(clock.instant());
        stateRepository.save(state);
    }
}
