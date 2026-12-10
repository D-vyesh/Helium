package com.helium.core.wallet.application;

public record AssignDepositAddressCommand(
    String assetCode,
    String networkCode,
    String address,
    String memo,
    Integer derivationIndex,
    String keyAlias,
    String custodyProvider
) {
    public AssignDepositAddressCommand(
        String assetCode,
        String networkCode,
        String address,
        String memo
    ) {
        this(assetCode, networkCode, address, memo, null, null, null);
    }
}
