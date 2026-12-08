package com.helium.core.admin.application;

import java.util.Optional;
import com.fasterxml.jackson.databind.JsonNode;
import com.helium.core.trading.domain.FeeAssetType;
import com.helium.core.trading.domain.FeeSchedule;
import com.helium.core.trading.infrastructure.FeeScheduleRepository;
import java.math.BigDecimal;
import java.time.Clock;
import org.springframework.stereotype.Component;

@Component
public class FeeScheduleUpdateCommandHandler implements GovernanceCommandHandler {

    private final FeeScheduleRepository feeScheduleRepository;
    private final Clock clock;

    public FeeScheduleUpdateCommandHandler(FeeScheduleRepository feeScheduleRepository, Clock clock) {
        this.feeScheduleRepository = feeScheduleRepository;
        this.clock = clock;
    }

    @Override
    public String supportedRequestType() {
        return "FEE_SCHEDULE_UPDATE";
    }

    @Override
    public void execute(JsonNode payload) {
        String marketSymbol = payload.path("marketSymbol").asText("").trim();
        if (marketSymbol.isEmpty()) {
            throw new IllegalArgumentException("marketSymbol is required");
        }
        BigDecimal makerFeeRate = requireRate(payload, "makerFeeRate");
        BigDecimal takerFeeRate = requireRate(payload, "takerFeeRate");
        boolean enabled = payload.path("enabled").asBoolean(true);

        Optional<FeeSchedule> current = feeScheduleRepository.findByMarketSymbol(marketSymbol);
        // Without an explicit sellFeeAsset an update keeps the schedule's current one; a new schedule
        // charges sellers in the quote asset, like the seeded USDT markets.
        FeeAssetType sellFeeAsset = sellFeeAsset(payload, current.map(FeeSchedule::sellFeeAsset).orElse(FeeAssetType.QUOTE));

        FeeSchedule feeSchedule = current
            .map(existing -> {
                existing.update(makerFeeRate, takerFeeRate, sellFeeAsset, enabled, clock.instant());
                return existing;
            })
            .orElseGet(() -> FeeSchedule.configure(marketSymbol, makerFeeRate, takerFeeRate, sellFeeAsset, enabled, clock.instant()));

        feeScheduleRepository.save(feeSchedule);
    }

    private static FeeAssetType sellFeeAsset(JsonNode payload, FeeAssetType fallback) {
        JsonNode value = payload.path("sellFeeAsset");
        if (value.isMissingNode() || value.isNull() || value.asText().isBlank()) {
            return fallback;
        }
        try {
            return FeeAssetType.valueOf(value.asText().trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("sellFeeAsset must be one of " + java.util.Arrays.toString(FeeAssetType.values()));
        }
    }

    private static BigDecimal requireRate(JsonNode payload, String field) {
        JsonNode value = payload.path(field);
        if (value.isMissingNode() || value.isNull() || value.asText().isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        try {
            return new BigDecimal(value.asText().trim());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(field + " must be a decimal number");
        }
    }
}
