package com.helium.core.wallet.application;

public class OfflineSignaturePendingException extends RuntimeException {
    public OfflineSignaturePendingException(String message) {
        super(message);
    }
}
