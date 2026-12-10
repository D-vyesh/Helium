package com.helium.core.wallet.application;

import java.math.BigDecimal;

/** Chain-specific unsigned payload prepared for persistence and custody signing. */
public record UnsignedTransactionDraft(
    String format,
    String builderVersion,
    String serializedPayload,
    String psbt,
    Long nonce,
    String recentBlockhash,
    String durableNonceAccount,
    BigDecimal fee,
    String metadata
) {
    public UnsignedTransactionDraft(
        String format,
        String builderVersion,
        String serializedPayload,
        String psbt,
        Long nonce,
        String recentBlockhash,
        BigDecimal fee,
        String metadata
    ) {
        this(format, builderVersion, serializedPayload, psbt, nonce, recentBlockhash, null, fee, metadata);
    }
}
