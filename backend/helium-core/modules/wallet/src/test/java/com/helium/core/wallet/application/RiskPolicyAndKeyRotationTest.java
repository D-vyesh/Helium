package com.helium.core.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.helium.core.compliance.application.AmlKycProvider;
import com.helium.core.wallet.domain.CustodyKey;
import com.helium.core.wallet.domain.CustodyKeyStatus;
import com.helium.core.wallet.domain.SigningAlgorithm;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.infrastructure.CustodyKeyRepository;
import com.helium.core.wallet.infrastructure.WithdrawalRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;

class RiskPolicyAndKeyRotationTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void enforces24HourVelocityLimitAndEmailVerifiedKycGate() {
        WithdrawalRepository withdrawalRepo = mock(WithdrawalRepository.class);
        AmlKycProvider kycProvider = mock(AmlKycProvider.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

        WithdrawalRiskPolicyService policy = new WithdrawalRiskPolicyService(
            withdrawalRepo,
            kycProvider,
            jdbc,
            clock,
            true,
            new BigDecimal("5.0"),
            new BigDecimal("100.0"),
            new BigDecimal("10000.0"),
            new BigDecimal("250000.0")
        );

        UUID userId = UUID.randomUUID();
        when(jdbc.query(any(String.class), any(ResultSetExtractor.class), eq(userId))).thenReturn(false);
        assertThatThrownBy(() -> policy.validateWithdrawalPolicy(userId, "BTC", new BigDecimal("1.0")))
            .isInstanceOf(WalletValidationException.class)
            .hasMessageContaining("verified email");

        when(jdbc.query(any(String.class), any(ResultSetExtractor.class), eq(userId))).thenReturn(true);
        when(kycProvider.verifyIdentity(eq(userId), any())).thenReturn(new AmlKycProvider.KycResult(true, "ref-1", null));
        when(withdrawalRepo.sumRecentActiveWithdrawals(eq(userId), eq("BTC"), any())).thenReturn(new BigDecimal("4.5"));

        assertThatThrownBy(() -> policy.validateWithdrawalPolicy(userId, "BTC", new BigDecimal("0.6")))
            .isInstanceOf(WalletValidationException.class)
            .hasMessageContaining("24-hour BTC velocity limit");

        assertThatCode(() -> policy.validateWithdrawalPolicy(userId, "BTC", new BigDecimal("0.5")))
            .doesNotThrowAnyException();
    }

    @Test
    void keyRotationFlushesVerifyOnlyKeyWithNullRetiredAtAndRejectsAlgorithmMismatch() {
        CustodyKeyRepository keyRepo = mock(CustodyKeyRepository.class);
        WalletAuditService auditService = mock(WalletAuditService.class);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        KeyRotationService service = new KeyRotationService(keyRepo, auditService, clock);

        CustodyKey existingActive = CustodyKey.register(
            "ETH", "kms-eth-v1", "1", "AWS_KMS", SigningAlgorithm.SECP256K1_ECDSA,
            "04" + "11".repeat(64), CustodyKeyStatus.ACTIVE, NOW.minusSeconds(3600)
        );
        when(keyRepo.findByAssetCodeAndStatus("ETH", CustodyKeyStatus.ACTIVE)).thenReturn(Optional.of(existingActive));
        when(keyRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> service.rotateActiveKey("ETH", "bad", "2", "AWS_KMS", SigningAlgorithm.ED25519, "aa".repeat(32), "admin"))
            .isInstanceOf(WalletValidationException.class)
            .hasMessageContaining("SECP256K1_ECDSA");

        CustodyKey rotated = service.rotateActiveKey(
            "ETH", "kms-eth-v2", "2", "AWS_KMS", SigningAlgorithm.SECP256K1_ECDSA, "04" + "22".repeat(64), "admin-1"
        );

        assertThat(existingActive.status()).isEqualTo(CustodyKeyStatus.VERIFY_ONLY);
        assertThat(existingActive.retiredAt()).isNull();
        assertThat(rotated.status()).isEqualTo(CustodyKeyStatus.ACTIVE);
        assertThat(rotated.keyAlias()).isEqualTo("kms-eth-v2");
        verify(keyRepo).flush();
        verify(auditService).record(WalletAuditEventType.CUSTODY_KEY_ROTATED, null, "admin-1", "ETH:kms-eth-v2");
    }
}
