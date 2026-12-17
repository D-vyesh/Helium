package com.helium.core.wallet.api;

import com.helium.core.wallet.application.SolAddressPoolService;
import com.helium.core.wallet.application.WalletActorService;
import com.helium.core.wallet.application.WalletAuditService;
import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.domain.HdWalletChain;
import com.helium.core.wallet.domain.HotColdPolicy;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.infrastructure.BlockchainNetworkRepository;
import com.helium.core.wallet.infrastructure.HdWalletChainRepository;
import com.helium.core.wallet.infrastructure.HotColdPolicyRepository;
import com.helium.core.wallet.infrastructure.blockchain.HdAddressGenerator;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/wallet")
public class HdWalletAdminController {
    private final HdWalletChainRepository hdWalletChainRepository;
    private final BlockchainNetworkRepository networkRepository;
    private final HotColdPolicyRepository hotColdPolicyRepository;
    private final HdAddressGenerator hdAddressGenerator;
    private final SolAddressPoolService solAddressPoolService;
    private final WalletActorService actorService;
    private final WalletAuditService auditService;
    private final Clock clock;

    public HdWalletAdminController(
        HdWalletChainRepository hdWalletChainRepository,
        BlockchainNetworkRepository networkRepository,
        HotColdPolicyRepository hotColdPolicyRepository,
        HdAddressGenerator hdAddressGenerator,
        SolAddressPoolService solAddressPoolService,
        WalletActorService actorService,
        WalletAuditService auditService,
        Clock clock
    ) {
        this.hdWalletChainRepository = hdWalletChainRepository;
        this.networkRepository = networkRepository;
        this.hotColdPolicyRepository = hotColdPolicyRepository;
        this.hdAddressGenerator = hdAddressGenerator;
        this.solAddressPoolService = solAddressPoolService;
        this.actorService = actorService;
        this.auditService = auditService;
        this.clock = clock;
    }

    @GetMapping("/hd-chains")
    public HdWalletOverviewResponse listHdChains() {
        List<HdChainView> chains = hdWalletChainRepository.findAll().stream()
            .map(chain -> new HdChainView(
                chain.id(),
                chain.networkCode(),
                chain.derivationPath(),
                chain.derivationScheme(),
                chain.btcNetworkParams(),
                chain.watchWalletName(),
                chain.currentIndex(),
                maskXpub(chain.xpub())
            ))
            .toList();
        return new HdWalletOverviewResponse(
            chains,
            solAddressPoolService.availableCount("SOL"),
            solAddressPoolService.availableCount("USDT_SPL")
        );
    }

    @PostMapping("/hd-chains")
    @Transactional
    public HdChainView configureHdChain(@RequestBody ConfigureHdChainRequest request) {
        String actorId = actorService.requireOperationsActor();
        String network = BlockchainNetwork.normalizeNetworkCode(request.networkCode());
        if ("SOL".equals(network) || "USDT_SPL".equals(network)) {
            throw new WalletValidationException("SOL uses pre-provisioned Ed25519 pool addresses, not BIP-32 xpub");
        }
        String sample = hdAddressGenerator.deriveAddress(network, request.xpub(), 0, request.btcNetworkParams());
        if (sample == null || sample.isBlank()) {
            throw new WalletValidationException("xpub failed test address derivation");
        }
        String cleanXpub = request.xpub().trim();
        String btcParams = request.btcNetworkParams() != null && !request.btcNetworkParams().isBlank()
            ? request.btcNetworkParams().trim().toUpperCase()
            : "MAINNET";
        String scheme = request.derivationScheme() != null && !request.derivationScheme().isBlank()
            ? request.derivationScheme().trim().toUpperCase()
            : ("BTC".equals(network) ? "BIP84_P2WPKH" : "BIP44_EVM");
        String path = request.derivationPath() != null && !request.derivationPath().isBlank()
            ? request.derivationPath().trim()
            : defaultDerivationPath(network, btcParams);
        Integer preservedIndex = hdWalletChainRepository.findByNetworkCode(network)
            .filter(existing -> existing.xpub().equals(cleanXpub))
            .map(HdWalletChain::currentIndex)
            .orElse(null);
        hdWalletChainRepository.findByNetworkCode(network).ifPresent(hdWalletChainRepository::delete);
        hdWalletChainRepository.flush();
        HdWalletChain chain = new HdWalletChain(
            network,
            cleanXpub,
            path,
            scheme,
            btcParams,
            request.watchWalletName()
        );
        if (preservedIndex != null) {
            chain.restoreCurrentIndex(preservedIndex);
        }
        HdWalletChain saved = hdWalletChainRepository.save(chain);
        auditService.record(WalletAuditEventType.HD_WALLET_CONFIGURED, saved.id(), actorId, network + " sample=" + sample);
        return new HdChainView(
            saved.id(),
            saved.networkCode(),
            saved.derivationPath(),
            saved.derivationScheme(),
            saved.btcNetworkParams(),
            saved.watchWalletName(),
            saved.currentIndex(),
            maskXpub(saved.xpub())
        );
    }

    @PostMapping("/address-pool")
    public PoolImportResponse importSolAddressPool(@RequestBody ImportPoolRequest request) {
        String actorId = actorService.requireOperationsActor();
        int imported = solAddressPoolService.importPoolEntries(request.networkCode(), request.custodyProvider(), request.entries());
        auditService.record(WalletAuditEventType.HD_WALLET_CONFIGURED, null, actorId,
            "imported " + imported + " pool addresses for " + request.networkCode());
        return new PoolImportResponse(
            BlockchainNetwork.normalizeNetworkCode(request.networkCode()),
            imported,
            solAddressPoolService.availableCount(request.networkCode())
        );
    }

    @GetMapping("/networks")
    public List<BlockchainNetworkAdminView> listNetworks() {
        return networkRepository.findAll().stream()
            .sorted(Comparator.comparing(BlockchainNetwork::networkCode))
            .map(HdWalletAdminController::toNetworkView)
            .toList();
    }

    @PutMapping("/networks/{networkCode}")
    @Transactional
    public BlockchainNetworkAdminView updateNetwork(
        @PathVariable String networkCode,
        @RequestBody UpdateNetworkConfigRequest request
    ) {
        String actorId = actorService.requireOperationsActor();
        BlockchainNetwork network = networkRepository.findById(BlockchainNetwork.normalizeNetworkCode(networkCode))
            .orElseThrow(() -> new WalletValidationException("network was not found"));
        network.updateConfiguration(
            request.expectedChainId(),
            request.tokenContractAddress(),
            request.tokenDecimals(),
            request.depositEnabled(),
            request.withdrawalEnabled(),
            request.sweepEnabled(),
            request.minSweepAmount(),
            request.withdrawalFee(),
            request.explorerTxUrlTemplate(),
            clock.instant()
        );
        networkRepository.save(network);
        auditService.record(WalletAuditEventType.NETWORK_REGISTERED, null, actorId, network.networkCode());
        return toNetworkView(network);
    }

    @GetMapping("/hot-cold-policies")
    public List<HotColdPolicyView> listPolicies() {
        return hotColdPolicyRepository.findAll().stream()
            .map(p -> new HotColdPolicyView(
                p.id(), p.assetCode(), p.networkCode(), p.hotAddress(), p.coldAddress(),
                p.maxHotBalance(), p.targetHotBalance(), p.minGasReserve(), p.sweepEnabled()
            ))
            .toList();
    }

    @PutMapping("/hot-cold-policies")
    @Transactional
    public HotColdPolicyView upsertPolicy(@RequestBody UpsertHotColdPolicyRequest request) {
        String actorId = actorService.requireOperationsActor();
        String asset = request.assetCode().trim().toUpperCase();
        String network = BlockchainNetwork.normalizeNetworkCode(request.networkCode());
        HotColdPolicy policy = hotColdPolicyRepository.findByAssetCodeAndNetworkCode(asset, network)
            .map(existing -> {
                existing.update(
                    request.hotAddress(),
                    request.coldAddress(),
                    request.maxHotBalance(),
                    request.targetHotBalance(),
                    request.minGasReserve(),
                    request.sweepEnabled(),
                    clock.instant()
                );
                return existing;
            })
            .orElseGet(() -> HotColdPolicy.create(
                asset,
                network,
                request.hotAddress(),
                request.coldAddress(),
                request.maxHotBalance(),
                request.targetHotBalance(),
                request.minGasReserve(),
                request.sweepEnabled(),
                clock.instant()
            ));
        HotColdPolicy saved = hotColdPolicyRepository.save(policy);
        auditService.record(WalletAuditEventType.HD_WALLET_CONFIGURED, saved.id(), actorId, "policy:" + asset + ":" + network);
        return new HotColdPolicyView(
            saved.id(), saved.assetCode(), saved.networkCode(), saved.hotAddress(), saved.coldAddress(),
            saved.maxHotBalance(), saved.targetHotBalance(), saved.minGasReserve(), saved.sweepEnabled()
        );
    }

    private static String defaultDerivationPath(String network, String btcParams) {
        if ("BTC".equals(network) || network.startsWith("BTC_")) {
            return "MAINNET".equalsIgnoreCase(btcParams) ? "m/84'/0'/0'/0" : "m/84'/1'/0'/0";
        }
        return "m/44'/60'/0'/0";
    }

    private static BlockchainNetworkAdminView toNetworkView(BlockchainNetwork n) {
        return new BlockchainNetworkAdminView(
            n.networkCode(), n.assetCode(), n.networkFamily(), n.expectedChainId(),
            n.tokenContractAddress(), n.tokenDecimals(), n.depositEnabled(), n.withdrawalEnabled(),
            n.sweepEnabled(), n.minSweepAmount(), n.withdrawalFee(), n.explorerTxUrlTemplate()
        );
    }

    private static String maskXpub(String xpub) {
        if (xpub == null || xpub.length() <= 14) {
            return "***";
        }
        return xpub.substring(0, 8) + "..." + xpub.substring(xpub.length() - 6);
    }

    public record HdWalletOverviewResponse(List<HdChainView> chains, long availableSolPool, long availableUsdtSplPool) {}
    public record HdChainView(UUID id, String networkCode, String derivationPath, String derivationScheme, String btcNetworkParams, String watchWalletName, int currentIndex, String maskedXpub) {}
    public record ConfigureHdChainRequest(String networkCode, String xpub, String derivationPath, String derivationScheme, String btcNetworkParams, String watchWalletName) {}
    public record ImportPoolRequest(String networkCode, String custodyProvider, List<SolAddressPoolService.PoolEntrySeed> entries) {}
    public record PoolImportResponse(String networkCode, int importedCount, long availableCount) {}
    public record UpdateNetworkConfigRequest(String expectedChainId, String tokenContractAddress, Integer tokenDecimals, boolean depositEnabled, boolean withdrawalEnabled, boolean sweepEnabled, BigDecimal minSweepAmount, BigDecimal withdrawalFee, String explorerTxUrlTemplate) {}
    public record BlockchainNetworkAdminView(String networkCode, String assetCode, String networkFamily, String expectedChainId, String tokenContractAddress, Integer tokenDecimals, boolean depositEnabled, boolean withdrawalEnabled, boolean sweepEnabled, BigDecimal minSweepAmount, BigDecimal withdrawalFee, String explorerTxUrlTemplate) {}
    public record UpsertHotColdPolicyRequest(String assetCode, String networkCode, String hotAddress, String coldAddress, BigDecimal maxHotBalance, BigDecimal targetHotBalance, BigDecimal minGasReserve, boolean sweepEnabled) {}
    public record HotColdPolicyView(UUID id, String assetCode, String networkCode, String hotAddress, String coldAddress, BigDecimal maxHotBalance, BigDecimal targetHotBalance, BigDecimal minGasReserve, boolean sweepEnabled) {}
}
