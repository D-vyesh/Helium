package com.helium.core.wallet.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;

public record BlockchainTransactionObservation(
    String network,
    String transactionId,
    String providerId,
    boolean observed,
    boolean canonical,
    Long blockHeightOrSlot,
    String blockHash,
    Long confirmations,
    String executionStatus,
    Instant observedAt,
    BigDecimal feePaid
) {
    public BlockchainTransactionObservation(
        String network,
        String transactionId,
        String providerId,
        boolean observed,
        boolean canonical,
        Long blockHeightOrSlot,
        String blockHash,
        Long confirmations,
        String executionStatus,
        Instant observedAt
    ) {
        this(network, transactionId, providerId, observed, canonical, blockHeightOrSlot, blockHash, confirmations, executionStatus, observedAt, null);
    }

    public boolean isOnChainFailure() {
        if (executionStatus == null) {
            return false;
        }
        String upper = executionStatus.toUpperCase(Locale.ROOT);
        return "REVERTED".equals(upper) || "FAILED".equals(upper);
    }

    public String agreementKey() {
        String normalizedStatus = executionStatus == null ? "" : executionStatus.toUpperCase(Locale.ROOT);
        if ("PROCESSED".equals(normalizedStatus) || "CONFIRMED".equals(normalizedStatus) || "FINALIZED".equals(normalizedStatus)) {
            normalizedStatus = "CONFIRMED_OR_FINALIZED";
        }
        return observed + "|" + canonical + "|" + blockHeightOrSlot + "|" + blockHash + "|" + normalizedStatus;
    }
}
