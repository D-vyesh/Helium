package com.helium.core.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.trading.domain.FeeAssetType;
import com.helium.core.trading.domain.FeeSchedule;
import com.helium.core.trading.infrastructure.FeeScheduleRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class FeeScheduleUpdateCommandHandlerTest {
    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");
    private final ObjectMapper objectMapper = new ObjectMapper();
    private FeeScheduleRepository repository;
    private FeeScheduleUpdateCommandHandler handler;

    @BeforeEach
    void setUp() {
        repository = mock(FeeScheduleRepository.class);
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        handler = new FeeScheduleUpdateCommandHandler(repository, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void newScheduleWithoutSellFeeAssetChargesInTheQuoteAsset() throws Exception {
        when(repository.findByMarketSymbol("BTC-USDT")).thenReturn(Optional.empty());

        handler.execute(objectMapper.readTree("{\"marketSymbol\":\"BTC-USDT\",\"makerFeeRate\":\"0.001\",\"takerFeeRate\":\"0.002\"}"));

        ArgumentCaptor<FeeSchedule> saved = ArgumentCaptor.forClass(FeeSchedule.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().sellFeeAsset()).isEqualTo(FeeAssetType.QUOTE);
    }

    @Test
    void updateWithoutSellFeeAssetKeepsTheCurrentOne() throws Exception {
        FeeSchedule existing = FeeSchedule.configure("BTC-USDT", new BigDecimal("0.001"), new BigDecimal("0.001"), FeeAssetType.BASE, true, NOW);
        when(repository.findByMarketSymbol("BTC-USDT")).thenReturn(Optional.of(existing));

        handler.execute(objectMapper.readTree("{\"marketSymbol\":\"BTC-USDT\",\"makerFeeRate\":\"0.0005\",\"takerFeeRate\":\"0.0007\"}"));

        assertThat(existing.sellFeeAsset()).isEqualTo(FeeAssetType.BASE);
    }

    @Test
    void explicitSellFeeAssetIsValidated() throws Exception {
        when(repository.findByMarketSymbol("BTC-USDT")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> handler.execute(objectMapper.readTree(
            "{\"marketSymbol\":\"BTC-USDT\",\"makerFeeRate\":\"0.001\",\"takerFeeRate\":\"0.001\",\"sellFeeAsset\":\"SELL_ASSET\"}"
        ))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("BASE");

        handler.execute(objectMapper.readTree(
            "{\"marketSymbol\":\"BTC-USDT\",\"makerFeeRate\":\"0.001\",\"takerFeeRate\":\"0.001\",\"sellFeeAsset\":\"base\"}"
        ));
        ArgumentCaptor<FeeSchedule> saved = ArgumentCaptor.forClass(FeeSchedule.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().sellFeeAsset()).isEqualTo(FeeAssetType.BASE);
    }

    @Test
    void missingRatesAreReportedByName() throws Exception {
        assertThatThrownBy(() -> handler.execute(objectMapper.readTree("{\"marketSymbol\":\"BTC-USDT\",\"makerFeeRate\":\"0.001\"}")))
            .hasMessageContaining("takerFeeRate");
    }
}
