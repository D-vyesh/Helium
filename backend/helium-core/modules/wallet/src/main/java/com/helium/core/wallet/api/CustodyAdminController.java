package com.helium.core.wallet.api;

import com.helium.core.wallet.application.CustodyAdminService;
import com.helium.core.wallet.application.CustodyAuditAdminView;
import com.helium.core.wallet.application.CustodyKeyAdminView;
import com.helium.core.wallet.application.CustodyProviderRouter;
import com.helium.core.wallet.application.CustodySignatureAdminView;
import com.helium.core.wallet.application.KeyRotationService;
import com.helium.core.wallet.application.SignatureStatusAdminView;
import com.helium.core.wallet.application.WalletActorService;
import com.helium.core.wallet.domain.CustodyKey;
import com.helium.core.wallet.domain.SigningAlgorithm;
import com.helium.core.wallet.domain.WalletValidationException;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin")
public class CustodyAdminController {
    private final CustodyAdminService adminService;
    private final CustodyProviderRouter providerRouter;
    private final KeyRotationService keyRotationService;
    private final WalletActorService actorService;

    public CustodyAdminController(CustodyAdminService adminService) {
        this(adminService, null, null, null);
    }

    @Autowired
    public CustodyAdminController(
        CustodyAdminService adminService,
        CustodyProviderRouter providerRouter,
        KeyRotationService keyRotationService,
        WalletActorService actorService
    ) {
        this.adminService = adminService;
        this.providerRouter = providerRouter;
        this.keyRotationService = keyRotationService;
        this.actorService = actorService;
    }

    @GetMapping("/custody/keys")
    public List<CustodyKeyAdminView> keys() {
        return adminService.keys();
    }

    @GetMapping("/custody/providers")
    public List<CustodyProviderRouter.ProviderStatusView> providers() {
        return providerRouter == null ? List.of() : providerRouter.providerStatuses();
    }

    @PostMapping("/custody/keys/bootstrap")
    public CustodyKeyAdminView bootstrapKey(@RequestBody BootstrapCustodyKeyRequest request) {
        if (keyRotationService == null || actorService == null) {
            throw new WalletValidationException("custody key bootstrap dependencies are unavailable");
        }
        String actorId = actorService.requireOperationsActor();
        if (request == null || request.algorithm() == null || request.algorithm().isBlank()) {
            throw new WalletValidationException("signing algorithm is required");
        }
        SigningAlgorithm algorithm;
        try {
            algorithm = SigningAlgorithm.valueOf(request.algorithm().trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new WalletValidationException("invalid signing algorithm: " + request.algorithm());
        }
        CustodyKey saved = keyRotationService.bootstrapInitialKey(
            request.assetCode(),
            request.keyAlias(),
            request.keyVersion() == null || request.keyVersion().isBlank() ? "v1" : request.keyVersion(),
            request.provider(),
            algorithm,
            request.publicKeyHex(),
            actorId
        );
        return new CustodyKeyAdminView(
            saved.assetCode(),
            saved.keyAlias(),
            saved.keyVersion(),
            saved.provider(),
            saved.algorithm(),
            saved.status(),
            saved.publicKeyHex() != null,
            saved.createdAt(),
            saved.activatedAt(),
            saved.retiredAt()
        );
    }

    @GetMapping("/custody/signatures")
    public List<CustodySignatureAdminView> signatures() {
        return adminService.signatures();
    }

    @GetMapping("/withdrawals/{withdrawalId}/signature-status")
    public ResponseEntity<SignatureStatusAdminView> signatureStatus(@PathVariable UUID withdrawalId) {
        return adminService.signatureStatus(withdrawalId).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/withdrawals/{withdrawalId}/audit")
    public List<CustodyAuditAdminView> audit(@PathVariable UUID withdrawalId) {
        return adminService.audit(withdrawalId);
    }

    public record BootstrapCustodyKeyRequest(
        String assetCode,
        String keyAlias,
        String keyVersion,
        String provider,
        String algorithm,
        String publicKeyHex
    ) {}
}
