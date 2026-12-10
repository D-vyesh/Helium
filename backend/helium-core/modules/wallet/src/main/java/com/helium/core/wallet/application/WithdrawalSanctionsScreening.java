package com.helium.core.wallet.application;

import com.helium.core.compliance.application.SanctionsScreeningProvider;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.domain.WalletValidationException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Screens withdrawal destinations and incoming deposits against the sanctions provider.
 * In staging/production where {@code helium.compliance.sanctions.required=true}, unconfigured
 * providers fail closed rather than letting unscreened crypto flows through.
 */
@Component
public class WithdrawalSanctionsScreening {
    private static final Logger log = LoggerFactory.getLogger(WithdrawalSanctionsScreening.class);

    private final SanctionsScreeningProvider provider;
    private final WalletAuditService auditService;
    private final TransactionTemplate auditTransaction;
    private final boolean required;

    public WithdrawalSanctionsScreening(
        SanctionsScreeningProvider provider,
        WalletAuditService auditService,
        PlatformTransactionManager transactionManager
    ) {
        this(provider, auditService, transactionManager, false);
    }

    @Autowired
    public WithdrawalSanctionsScreening(
        SanctionsScreeningProvider provider,
        WalletAuditService auditService,
        PlatformTransactionManager transactionManager,
        @Value("${helium.compliance.sanctions.required:false}") boolean required
    ) {
        this.provider = provider;
        this.auditService = auditService;
        this.auditTransaction = new TransactionTemplate(transactionManager);
        this.auditTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.required = required;
    }

    public void requireNotSanctioned(UUID userId, String assetCode, String networkCode, String address, String action) {
        if (!provider.isConfigured()) {
            if (required) {
                log.error("Sanctions provider is required but not configured; blocking {} for {}", action, userId);
                recordBlock(userId, action + " blocked (sanctions unconfigured): " + networkCode);
                throw new WalletValidationException("sanctions screening service is required and unavailable");
            }
            return;
        }
        if (!provider.isAddressSanctioned(assetCode, networkCode, address)) {
            return;
        }
        log.warn("Sanctions screening blocked {} for user {} on {}", action, userId, networkCode);
        recordBlock(userId, action + " blocked: " + networkCode + " " + address);
        throw new WalletValidationException("destination address cannot be used for withdrawals");
    }

    public boolean isDepositSanctioned(UUID userId, String assetCode, String networkCode, String address, String txHash) {
        if (!provider.isConfigured()) {
            return false;
        }
        boolean hit = provider.isDepositSanctioned(assetCode, networkCode, address, txHash);
        if (hit) {
            log.warn("Deposit sanctions hit for user {} on {} tx {}", userId, networkCode, txHash);
            String details = truncate("deposit flagged: " + networkCode + " " + txHash, 500);
            auditTransaction.executeWithoutResult(status ->
                auditService.record(WalletAuditEventType.DEPOSIT_SANCTIONS_BLOCKED, userId, userId.toString(), details)
            );
        }
        return hit;
    }

    private void recordBlock(UUID userId, String details) {
        String truncated = truncate(details, 500);
        auditTransaction.executeWithoutResult(status ->
            auditService.record(WalletAuditEventType.WITHDRAWAL_SANCTIONS_BLOCKED, userId, userId.toString(), truncated)
        );
    }

    private static String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
