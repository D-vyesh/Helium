package com.helium.core.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.helium.core.authuser.application.SecurityContextData;
import com.helium.core.authuser.application.TotpPort;
import com.helium.core.compliance.application.SanctionsScreeningProvider;
import com.helium.core.wallet.domain.Asset;
import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.domain.WithdrawalWhitelistEntry;
import com.helium.core.wallet.domain.WithdrawalWhitelistSettings;
import com.helium.core.wallet.infrastructure.AssetRepository;
import com.helium.core.wallet.infrastructure.BlockchainNetworkRepository;
import com.helium.core.wallet.infrastructure.WithdrawalWhitelistEntryRepository;
import com.helium.core.wallet.infrastructure.WithdrawalWhitelistSettingsRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class WithdrawalWhitelistServiceTest {
    private static final String ADDRESS = "0x52908400098527886E0F7030069857D2E4169EE7";
    private static final String OTHER_ADDRESS = "0xde709f2102306220921060314715629080e2fb77";
    private static final SecurityContextData CONTEXT = SecurityContextData.system();

    private final UUID userId = UUID.randomUUID();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-08T10:00:00Z"));
    private final List<WithdrawalWhitelistEntry> entries = new ArrayList<>();
    private final Map<UUID, WithdrawalWhitelistSettings> settings = new HashMap<>();

    private TotpPort totpPort;
    private SanctionsScreeningProvider sanctions;
    private WalletAuditService auditService;
    private WithdrawalWhitelistService service;

    @BeforeEach
    void setUp() {
        WithdrawalWhitelistEntryRepository entryRepository = mock(WithdrawalWhitelistEntryRepository.class);
        when(entryRepository.save(any(WithdrawalWhitelistEntry.class))).thenAnswer(invocation -> {
            entries.add(invocation.getArgument(0));
            return invocation.getArgument(0);
        });
        when(entryRepository.findAllByUserIdAndRemovedAtIsNullOrderByCreatedAtAsc(any())).thenAnswer(invocation ->
            entries.stream().filter(entry -> entry.userId().equals(invocation.getArgument(0)) && entry.removedAt() == null).toList()
        );
        when(entryRepository.findAllByUserIdAndNetworkCodeAndAddressAndRemovedAtIsNull(any(), any(), any())).thenAnswer(invocation ->
            entries.stream()
                .filter(entry -> entry.userId().equals(invocation.getArgument(0)))
                .filter(entry -> entry.networkCode().equals(invocation.getArgument(1)))
                .filter(entry -> entry.address().equals(invocation.getArgument(2)))
                .filter(entry -> entry.removedAt() == null)
                .toList()
        );
        when(entryRepository.findById(any())).thenAnswer(invocation ->
            entries.stream().filter(entry -> entry.id().equals(invocation.getArgument(0))).findFirst()
        );

        WithdrawalWhitelistSettingsRepository settingsRepository = mock(WithdrawalWhitelistSettingsRepository.class);
        when(settingsRepository.findById(any())).thenAnswer(invocation -> Optional.ofNullable(settings.get(invocation.<UUID>getArgument(0))));
        when(settingsRepository.save(any(WithdrawalWhitelistSettings.class))).thenAnswer(invocation -> {
            WithdrawalWhitelistSettings saved = invocation.getArgument(0);
            settings.put(saved.userId(), saved);
            return saved;
        });

        AssetRepository assetRepository = mock(AssetRepository.class);
        when(assetRepository.findById("ETH")).thenReturn(Optional.of(Asset.register("ETH", "Ether", 18, true, true, clock.instant())));
        BlockchainNetworkRepository networkRepository = mock(BlockchainNetworkRepository.class);
        when(networkRepository.findById("ETH")).thenReturn(Optional.of(BlockchainNetwork.register(
            "ETH", "ETH", "Ethereum", 12, true, true, new BigDecimal("0.001"), new BigDecimal("0.0005"), clock.instant()
        )));

        totpPort = mock(TotpPort.class);
        sanctions = mock(SanctionsScreeningProvider.class);
        when(sanctions.isConfigured()).thenReturn(false);
        auditService = mock(WalletAuditService.class);

        service = new WithdrawalWhitelistService(
            entryRepository,
            settingsRepository,
            assetRepository,
            networkRepository,
            new WithdrawalAddressValidator(),
            new WithdrawalSanctionsScreening(sanctions, auditService, mock(PlatformTransactionManager.class)),
            mock(WalletIdempotencyLockService.class),
            auditService,
            totpPort,
            clock,
            Duration.ofHours(24)
        );
    }

    @Test
    void withoutEnforcementAnyDestinationIsAllowed() {
        assertThatCode(() -> service.requireAllowedDestination(userId, "ETH", OTHER_ADDRESS, null)).doesNotThrowAnyException();
    }

    @Test
    void newEntryIsLockedForTheWaitingPeriod() {
        service.setEnforcement(userId, true, null, CONTEXT);
        WithdrawalWhitelistService.EntryView entry = service.add(userId, add(ADDRESS, null), CONTEXT);

        assertThat(entry.active()).isFalse();
        assertThat(entry.activeFrom()).isEqualTo(clock.instant().plus(Duration.ofHours(24)));
        assertThatThrownBy(() -> service.requireAllowedDestination(userId, "ETH", ADDRESS, null))
            .isInstanceOf(WalletValidationException.class)
            .hasMessageContaining("waiting period");

        clock.advance(Duration.ofHours(24));
        assertThatCode(() -> service.requireAllowedDestination(userId, "ETH", ADDRESS, null)).doesNotThrowAnyException();
        assertThat(service.view(userId).entries()).singleElement().extracting(WithdrawalWhitelistService.EntryView::active).isEqualTo(true);
    }

    @Test
    void enforcementRefusesAddressesThatAreNotListedOrWereRemoved() {
        service.setEnforcement(userId, true, null, CONTEXT);
        WithdrawalWhitelistService.EntryView entry = service.add(userId, add(ADDRESS, null), CONTEXT);
        clock.advance(Duration.ofHours(25));

        assertThatThrownBy(() -> service.requireAllowedDestination(userId, "ETH", OTHER_ADDRESS, null))
            .hasMessageContaining("not on your withdrawal allowlist");
        assertThatThrownBy(() -> service.requireAllowedDestination(userId, "ETH", ADDRESS, "memo-1"))
            .as("memo is part of the destination")
            .hasMessageContaining("not on your withdrawal allowlist");

        service.remove(userId, entry.id());
        assertThatThrownBy(() -> service.requireAllowedDestination(userId, "ETH", ADDRESS, null))
            .hasMessageContaining("not on your withdrawal allowlist");
        verify(auditService).record(eq(WalletAuditEventType.WITHDRAWAL_WHITELIST_ENTRY_REMOVED), eq(entry.id()), anyString(), anyString());
    }

    @Test
    void addingRequiresATotpCodeWhenTwoFactorIsOn() {
        when(totpPort.isEnabled(userId)).thenReturn(true);

        assertThatThrownBy(() -> service.add(userId, add(ADDRESS, null), CONTEXT))
            .hasMessageContaining("totpCode is required");
        assertThat(entries).isEmpty();

        service.add(userId, add(ADDRESS, "123456"), CONTEXT);
        verify(totpPort).verifySensitiveAction(userId, "123456", CONTEXT);
        assertThat(entries).hasSize(1);
    }

    @Test
    void addingNeedsNoCodeWhenTwoFactorIsOff() {
        service.add(userId, add(ADDRESS, null), CONTEXT);

        verify(totpPort, never()).verifySensitiveAction(any(), any(), any());
        assertThat(entries).hasSize(1);
    }

    @Test
    void duplicateDestinationIsRefused() {
        service.add(userId, add(ADDRESS, null), CONTEXT);

        assertThatThrownBy(() -> service.add(userId, add(ADDRESS, null), CONTEXT))
            .hasMessageContaining("already on the withdrawal allowlist");
    }

    @Test
    void anotherUsersEntryCannotBeRemoved() {
        WithdrawalWhitelistService.EntryView entry = service.add(userId, add(ADDRESS, null), CONTEXT);

        assertThatThrownBy(() -> service.remove(UUID.randomUUID(), entry.id()))
            .hasMessageContaining("not found");
        assertThat(entries.get(0).removedAt()).isNull();
    }

    @Test
    void switchingEnforcementOffNeedsTotpAndOnlyTakesEffectAfterTheWaitingPeriod() {
        when(totpPort.isEnabled(userId)).thenReturn(true);
        service.setEnforcement(userId, true, null, CONTEXT);

        assertThatThrownBy(() -> service.setEnforcement(userId, false, null, CONTEXT))
            .hasMessageContaining("totpCode is required");

        WithdrawalWhitelistService.WhitelistView view = service.setEnforcement(userId, false, "654321", CONTEXT);
        assertThat(view.enforced()).isTrue();
        assertThat(view.enforcementEndsAt()).isEqualTo(clock.instant().plus(Duration.ofHours(24)));
        assertThatThrownBy(() -> service.requireAllowedDestination(userId, "ETH", OTHER_ADDRESS, null))
            .hasMessageContaining("not on your withdrawal allowlist");

        clock.advance(Duration.ofHours(24));
        assertThat(service.view(userId).enforced()).isFalse();
        assertThatCode(() -> service.requireAllowedDestination(userId, "ETH", OTHER_ADDRESS, null)).doesNotThrowAnyException();
    }

    @Test
    void switchingEnforcementBackOnCancelsAPendingSwitchOff() {
        service.setEnforcement(userId, true, null, CONTEXT);
        service.setEnforcement(userId, false, null, CONTEXT);

        WithdrawalWhitelistService.WhitelistView view = service.setEnforcement(userId, true, null, CONTEXT);

        assertThat(view.enforcementEndsAt()).isNull();
        clock.advance(Duration.ofDays(2));
        assertThat(service.view(userId).enforced()).isTrue();
    }

    @Test
    void sanctionedAddressCannotBeAdded() {
        when(sanctions.isConfigured()).thenReturn(true);
        when(sanctions.isAddressSanctioned("ETH", "ETH", ADDRESS)).thenReturn(true);

        assertThatThrownBy(() -> service.add(userId, add(ADDRESS, null), CONTEXT))
            .hasMessageContaining("cannot be used for withdrawals");
        assertThat(entries).isEmpty();
    }

    private static WithdrawalWhitelistService.AddEntryCommand add(String address, String totpCode) {
        return new WithdrawalWhitelistService.AddEntryCommand("eth", "eth", address, null, "cold storage", totpCode);
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
