package com.helium.core.wallet.application;

import com.helium.core.compliance.application.AmlKycProvider;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.infrastructure.WithdrawalRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Enforces trailing 24-hour per-asset withdrawal velocity limits and optional KYC verification gates
 * before customer withdrawals lock funds.
 */
@Service
public class WithdrawalRiskPolicyService {
    private final WithdrawalRepository withdrawalRepository;
    private final AmlKycProvider amlKycProvider;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final boolean kycRequired;
    private final Map<String, BigDecimal> dailyLimits;

    @Autowired
    public WithdrawalRiskPolicyService(
        WithdrawalRepository withdrawalRepository,
        @Autowired(required = false) AmlKycProvider amlKycProvider,
        JdbcTemplate jdbcTemplate,
        Clock clock,
        @Value("${helium.wallet.kyc.required:false}") boolean kycRequired,
        @Value("${helium.wallet.risk.daily-btc-limit:5.0}") BigDecimal dailyBtcLimit,
        @Value("${helium.wallet.risk.daily-eth-limit:100.0}") BigDecimal dailyEthLimit,
        @Value("${helium.wallet.risk.daily-sol-limit:10000.0}") BigDecimal dailySolLimit,
        @Value("${helium.wallet.risk.daily-usdt-limit:250000.0}") BigDecimal dailyUsdtLimit
    ) {
        this.withdrawalRepository = withdrawalRepository;
        this.amlKycProvider = amlKycProvider;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
        this.kycRequired = kycRequired;
        this.dailyLimits = Map.of(
            "BTC", dailyBtcLimit,
            "ETH", dailyEthLimit,
            "SOL", dailySolLimit,
            "USDT", dailyUsdtLimit
        );
    }

    public void validateWithdrawalPolicy(UUID userId, String assetCode, BigDecimal amount) {
        if (kycRequired) {
            requireVerifiedKyc(userId);
        }
        BigDecimal limit = dailyLimits.get(assetCode.trim().toUpperCase());
        if (limit != null && limit.signum() > 0) {
            BigDecimal recentTotal = withdrawalRepository.sumRecentActiveWithdrawals(
                userId, assetCode.trim().toUpperCase(), clock.instant().minus(Duration.ofHours(24))
            );
            BigDecimal projected = (recentTotal == null ? BigDecimal.ZERO : recentTotal).add(amount);
            if (projected.compareTo(limit) > 0) {
                throw new WalletValidationException(
                    "withdrawal exceeds 24-hour " + assetCode + " velocity limit (" + limit.stripTrailingZeros().toPlainString() + ")"
                );
            }
        }
    }

    private void requireVerifiedKyc(UUID userId) {
        Boolean emailVerified = jdbcTemplate.query(
            "select email_verified_at is not null from auth_user_accounts where id = ?",
            rs -> rs.next() ? rs.getBoolean(1) : Boolean.FALSE,
            userId
        );
        if (!Boolean.TRUE.equals(emailVerified)) {
            throw new WalletValidationException("KYC verification requires verified email before real crypto withdrawal");
        }
        if (amlKycProvider != null) {
            AmlKycProvider.KycResult kycResult = amlKycProvider.verifyIdentity(userId, Map.of("userId", userId.toString()));
            if (!kycResult.approved()) {
                throw new WalletValidationException(
                    kycResult.rejectionReason() == null ? "KYC verification not approved" : kycResult.rejectionReason()
                );
            }
        }
    }
}
