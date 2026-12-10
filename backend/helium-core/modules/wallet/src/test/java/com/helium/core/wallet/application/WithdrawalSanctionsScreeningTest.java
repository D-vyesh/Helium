package com.helium.core.wallet.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.helium.core.compliance.application.SanctionsScreeningProvider;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.domain.WalletValidationException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class WithdrawalSanctionsScreeningTest {
    private final UUID userId = UUID.randomUUID();
    private final SanctionsScreeningProvider provider = mock(SanctionsScreeningProvider.class);
    private final WalletAuditService auditService = mock(WalletAuditService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final WithdrawalSanctionsScreening screening = new WithdrawalSanctionsScreening(provider, auditService, transactionManager);

    @Test
    void unconfiguredProviderIsNotAskedWhenOptional() {
        when(provider.isConfigured()).thenReturn(false);

        assertThatCode(() -> screening.requireNotSanctioned(userId, "BTC", "BTC", "1BoatSLRHtKNngkdXEeobR76b53LETtpyT", "withdrawal request"))
            .doesNotThrowAnyException();
        verify(provider, never()).isAddressSanctioned(any(), any(), any());
    }

    @Test
    void unconfiguredProviderFailsClosedWhenRequired() {
        when(provider.isConfigured()).thenReturn(false);
        WithdrawalSanctionsScreening strictScreening = new WithdrawalSanctionsScreening(provider, auditService, transactionManager, true);

        assertThatThrownBy(() -> strictScreening.requireNotSanctioned(userId, "USDT", "USDT_ERC20", "0x52908400098527886E0F7030069857D2E4169EE7", "withdrawal request"))
            .isInstanceOf(WalletValidationException.class)
            .hasMessageContaining("required and unavailable");
        verify(auditService).record(eq(WalletAuditEventType.WITHDRAWAL_SANCTIONS_BLOCKED), eq(userId), eq(userId.toString()), anyString());
    }

    @Test
    void cleanAddressPasses() {
        when(provider.isConfigured()).thenReturn(true);

        assertThatCode(() -> screening.requireNotSanctioned(userId, "BTC", "BTC", "1BoatSLRHtKNngkdXEeobR76b53LETtpyT", "withdrawal request"))
            .doesNotThrowAnyException();
        verify(auditService, never()).record(any(), any(), any(), any());
    }

    @Test
    void sanctionedAddressIsRefusedAndTheBlockIsAuditedInItsOwnTransaction() {
        when(provider.isConfigured()).thenReturn(true);
        when(provider.isAddressSanctioned("BTC", "BTC", "1BoatSLRHtKNngkdXEeobR76b53LETtpyT")).thenReturn(true);

        assertThatThrownBy(() -> screening.requireNotSanctioned(userId, "BTC", "BTC", "1BoatSLRHtKNngkdXEeobR76b53LETtpyT", "withdrawal request"))
            .isInstanceOf(WalletValidationException.class)
            .hasMessageContaining("cannot be used for withdrawals");
        verify(auditService).record(eq(WalletAuditEventType.WITHDRAWAL_SANCTIONS_BLOCKED), eq(userId), eq(userId.toString()), anyString());
        verify(transactionManager).getTransaction(any());
    }
}
