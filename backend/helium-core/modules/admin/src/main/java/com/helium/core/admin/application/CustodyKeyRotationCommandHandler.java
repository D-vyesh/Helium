package com.helium.core.admin.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.helium.core.wallet.application.KeyRotationService;
import com.helium.core.wallet.domain.SigningAlgorithm;
import com.helium.core.wallet.domain.WalletValidationException;
import org.springframework.stereotype.Component;

@Component
public class CustodyKeyRotationCommandHandler implements GovernanceCommandHandler {

    private final KeyRotationService keyRotationService;

    public CustodyKeyRotationCommandHandler(KeyRotationService keyRotationService) {
        this.keyRotationService = keyRotationService;
    }

    @Override
    public String supportedRequestType() {
        return "CUSTODY_KEY_ROTATION";
    }

    @Override
    public void execute(JsonNode payload) {
        String assetCode = requiredText(payload, "assetCode");
        String newKeyAlias = requiredText(payload, "newKeyAlias");
        String newKeyVersion = requiredText(payload, "newKeyVersion");
        String provider = requiredText(payload, "provider");
        String algorithmStr = requiredText(payload, "algorithm");
        SigningAlgorithm algorithm;
        try {
            algorithm = SigningAlgorithm.valueOf(algorithmStr.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new WalletValidationException("invalid signing algorithm: " + algorithmStr);
        }
        String publicKeyHex = payload.path("publicKeyHex").asText("");
        String actorId = payload.path("actorId").asText("GOVERNANCE");

        keyRotationService.rotateActiveKey(
            assetCode,
            newKeyAlias,
            newKeyVersion,
            provider,
            algorithm,
            publicKeyHex,
            actorId
        );
    }

    private static String requiredText(JsonNode payload, String field) {
        String val = payload.path(field).asText("");
        if (val == null || val.isBlank()) {
            throw new WalletValidationException("custody rotation payload missing required field: " + field);
        }
        return val.trim();
    }
}
