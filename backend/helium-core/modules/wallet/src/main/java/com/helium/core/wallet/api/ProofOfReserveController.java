package com.helium.core.wallet.api;

import com.helium.core.ledger.application.ProofOfReserveService;
import com.helium.core.wallet.domain.Asset;
import com.helium.core.wallet.domain.HotColdPolicy;
import com.helium.core.wallet.infrastructure.HotColdPolicyRepository;
import com.helium.core.wallet.infrastructure.blockchain.BlockchainProviderRegistry;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/por")
public class ProofOfReserveController {
    private final ProofOfReserveService porService;
    private final HotColdPolicyRepository policyRepository;
    private final BlockchainProviderRegistry providerRegistry;

    public ProofOfReserveController(ProofOfReserveService porService) {
        this(porService, null, null);
    }

    @Autowired
    public ProofOfReserveController(
        ProofOfReserveService porService,
        HotColdPolicyRepository policyRepository,
        BlockchainProviderRegistry providerRegistry
    ) {
        this.porService = porService;
        this.policyRepository = policyRepository;
        this.providerRegistry = providerRegistry;
    }

    @GetMapping("/snapshot/{assetCode}")
    public ResponseEntity<ProofOfReserveService.PoRSnapshot> getSnapshot(@PathVariable String assetCode) {
        return ResponseEntity.ok(porService.generateSnapshot(assetCode));
    }

    @GetMapping("/snapshot/{assetCode}/onchain")
    public ResponseEntity<OnChainPoRReport> getOnChainSnapshot(@PathVariable String assetCode) {
        String asset = Asset.normalizeCode(assetCode);
        ProofOfReserveService.PoRSnapshot snapshot = porService.generateSnapshot(asset);
        BigDecimal totalReserves = BigDecimal.ZERO;
        if (policyRepository != null && providerRegistry != null) {
            for (HotColdPolicy policy : policyRepository.findAll()) {
                if (!asset.equals(policy.assetCode())) {
                    continue;
                }
                var provider = providerRegistry.getProvider(policy.networkCode()).orElse(null);
                if (provider == null) {
                    continue;
                }
                totalReserves = totalReserves
                    .add(provider.getAddressBalance(asset, policy.networkCode(), policy.hotAddress()))
                    .add(provider.getAddressBalance(asset, policy.networkCode(), policy.coldAddress()));
            }
        }
        BigDecimal ratio = snapshot.totalLiabilities().signum() == 0
            ? BigDecimal.ONE
            : totalReserves.divide(snapshot.totalLiabilities(), 4, RoundingMode.HALF_UP);
        return ResponseEntity.ok(new OnChainPoRReport(
            asset,
            snapshot.totalLiabilities(),
            totalReserves,
            ratio,
            snapshot.merkleRoot()
        ));
    }

    public record OnChainPoRReport(
        String assetCode,
        BigDecimal totalLiabilities,
        BigDecimal totalOnChainReserves,
        BigDecimal reserveRatio,
        String merkleRoot
    ) {}
}
