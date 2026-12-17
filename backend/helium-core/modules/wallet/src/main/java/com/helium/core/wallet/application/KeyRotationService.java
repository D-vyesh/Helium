package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.Asset;
import com.helium.core.wallet.domain.CustodyKey;
import com.helium.core.wallet.domain.CustodyKeyStatus;
import com.helium.core.wallet.domain.SigningAlgorithm;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.infrastructure.CustodyKeyRepository;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class KeyRotationService {
    private final CustodyKeyRepository custodyKeyRepository;
    private final WalletAuditService auditService;
    private final CustodyProviderRouter providerRouter;
    private final Clock clock;

    public KeyRotationService(CustodyKeyRepository custodyKeyRepository, WalletAuditService auditService, Clock clock) {
        this(custodyKeyRepository, auditService, null, clock);
    }

    @Autowired
    public KeyRotationService(
        CustodyKeyRepository custodyKeyRepository,
        WalletAuditService auditService,
        CustodyProviderRouter providerRouter,
        Clock clock
    ) {
        this.custodyKeyRepository = custodyKeyRepository;
        this.auditService = auditService;
        this.providerRouter = providerRouter;
        this.clock = clock;
    }

    /**
     * Registers the initial ACTIVE custody key for an asset when none exists yet.
     * Live rotations once an ACTIVE key exists must go through maker/checker governance.
     */
    @Transactional
    public CustodyKey bootstrapInitialKey(
        String assetCode,
        String keyAlias,
        String keyVersion,
        String provider,
        SigningAlgorithm algorithm,
        String publicKeyHex,
        String actorId
    ) {
        String asset = Asset.normalizeCode(assetCode);
        if (custodyKeyRepository.findByAssetCodeAndStatus(asset, CustodyKeyStatus.ACTIVE).isPresent()) {
            throw new WalletValidationException(
                "an ACTIVE custody key already exists for " + asset + "; use governance CUSTODY_KEY_ROTATION to rotate live keys"
            );
        }
        return rotateActiveKey(asset, keyAlias, keyVersion, provider, algorithm, publicKeyHex, actorId);
    }

    @Transactional
    public CustodyKey rotateActiveKey(
        String assetCode,
        String newKeyAlias,
        String newKeyVersion,
        String provider,
        SigningAlgorithm algorithm,
        String publicKeyHex,
        String actorId
    ) {
        String asset = Asset.normalizeCode(assetCode);
        validateKeySpec(asset, provider, algorithm, publicKeyHex);
        if (providerRouter != null) {
            providerRouter.requiredProvider(provider);
        }
        custodyKeyRepository.findByAssetCodeAndStatus(asset, CustodyKeyStatus.ACTIVE)
            .ifPresent(oldKey -> {
                oldKey.verifyOnly(clock.instant());
                custodyKeyRepository.flush();
            });
        CustodyKey newKey = custodyKeyRepository.save(CustodyKey.register(
            asset,
            newKeyAlias,
            newKeyVersion,
            provider,
            algorithm,
            publicKeyHex,
            CustodyKeyStatus.ACTIVE,
            clock.instant()
        ));
        auditService.record(WalletAuditEventType.CUSTODY_KEY_ROTATED, null, actorId, asset + ":" + newKeyAlias);
        return newKey;
    }

    private static void validateKeySpec(String asset, String provider, SigningAlgorithm algorithm, String publicKeyHex) {
        if (provider == null || provider.isBlank()) {
            throw new WalletValidationException("custody provider is required");
        }
        if (algorithm == null) {
            throw new WalletValidationException("signing algorithm is required");
        }
        if ("BTC".equals(asset)) {
            if (algorithm != SigningAlgorithm.BTC_PSBT && algorithm != SigningAlgorithm.SECP256K1_ECDSA) {
                throw new WalletValidationException("BTC key algorithm must be BTC_PSBT or SECP256K1_ECDSA");
            }
        } else if ("ETH".equals(asset)) {
            if (algorithm != SigningAlgorithm.SECP256K1_ECDSA) {
                throw new WalletValidationException("ETH key algorithm must be SECP256K1_ECDSA");
            }
        } else if ("SOL".equals(asset)) {
            if (algorithm != SigningAlgorithm.ED25519) {
                throw new WalletValidationException("SOL key algorithm must be ED25519");
            }
        }
        if (publicKeyHex != null && !publicKeyHex.isBlank()) {
            byte[] decoded = CryptoEncoding.decodeHex(publicKeyHex, "publicKeyHex");
            if (algorithm == SigningAlgorithm.ED25519 && decoded.length != 32) {
                throw new WalletValidationException("ED25519 publicKeyHex must be 32 bytes");
            }
            if (algorithm == SigningAlgorithm.SECP256K1_ECDSA
                && decoded.length != 20 && decoded.length != 33 && decoded.length != 64 && decoded.length != 65) {
                throw new WalletValidationException("SECP256K1_ECDSA publicKeyHex must be 20, 33, 64, or 65 bytes");
            }
        }
    }
}
