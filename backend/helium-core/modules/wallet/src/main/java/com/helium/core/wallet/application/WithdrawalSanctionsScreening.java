package com.helium.core.wallet.application;

import com.helium.core.compliance.application.SanctionsScreeningProvider;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.domain.WalletValidationException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Screens withdrawal destinations against the sanctions provider when one is configured. Without a
 * configured provider nothing is screened (local and demo deployments). A provider that is configured
 * but failing answers "sanctioned", so withdrawals are held rather than let through.
 */
@Component
public class WithdrawalSanctionsScreening {
    private static final Logger log = LoggerFactory.getLogger(WithdrawalSanctionsScreening.class);

    private final SanctionsScreeningProvider provider;
    private final WalletAuditService auditService;
    private final TransactionTemplate auditTransaction;

    public WithdrawalSanctionsScreening(
        SanctionsScreeningProvider provider,
        WalletAuditService auditService,
        PlatformTransactionManager transactionManager
    ) {
        this.provider = provider;
        this.auditService = auditService;
        this.auditTransaction = new TransactionTemplate(transactionManager);
        this.auditTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Throws when {@code address} is sanctioned. The audit record of the block is written in its own
     * transaction so it survives the rollback of the rejected request.
     */
    public void requireNotSanctioned(UUID userId, String assetCode, String networkCode, String address, String action) {
        if (!provider.isConfigured()) {
            return;
        }
        if (!provider.isAddressSanctioned(assetCode, address)) {
            return;
        }
        log.warn("Sanctions screening blocked {} for user {} on {}", action, userId, networkCode);
        String details = truncate(action + " blocked: " + networkCode + " " + address, 1000);
        auditTransaction.executeWithoutResult(status ->
            auditService.record(WalletAuditEventType.WITHDRAWAL_SANCTIONS_BLOCKED, userId, userId.toString(), details)
        );
        throw new WalletValidationException("destination address cannot be used for withdrawals");
    }

    private static String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
