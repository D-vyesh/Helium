package com.helium.core.wallet.infrastructure.blockchain;

import com.helium.core.authuser.application.TrustedSystemActorAuthentication;
import com.helium.core.wallet.application.BlockchainCanonicalBlockService;
import com.helium.core.wallet.application.BlockchainConsensusStatus;
import com.helium.core.wallet.application.BlockchainObservationConsensus;
import com.helium.core.wallet.application.BlockchainObservationConsensusService;
import com.helium.core.wallet.application.DepositService;
import com.helium.core.wallet.application.DetectDepositCommand;
import com.helium.core.wallet.application.UpdateDepositConfirmationsCommand;
import com.helium.core.wallet.application.WalletAuditService;
import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.domain.ChainMonitorState;
import com.helium.core.wallet.domain.Deposit;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.infrastructure.BlockchainNetworkRepository;
import com.helium.core.wallet.infrastructure.ChainMonitorStateRepository;
import com.helium.core.wallet.infrastructure.DepositRepository;
import com.helium.core.wallet.infrastructure.rpc.BlockchainProviderPool;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnProperty(prefix = "helium.wallet.chain-monitor", name = "enabled", havingValue = "true")
public class ChainMonitorJob {
    private static final Logger log = LoggerFactory.getLogger(ChainMonitorJob.class);
    private static final Duration CANONICAL_BLOCK_RETENTION = Duration.ofDays(7);

    private final BlockchainProviderRegistry registry;
    private final DepositService depositService;
    private final BlockchainNetworkRepository networkRepository;
    private final ChainMonitorStateRepository monitorStateRepository;
    private final DepositRepository depositRepository;
    private final WalletAuditService auditService;
    private final BlockchainProviderPool providerPool;
    private final BlockchainObservationConsensusService consensusService;
    private final BlockchainCanonicalBlockService canonicalBlockService;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;
    private final ExecutorService executor = Executors.newFixedThreadPool(3);

    public ChainMonitorJob(
        BlockchainProviderRegistry registry,
        DepositService depositService,
        BlockchainNetworkRepository networkRepository,
        ChainMonitorStateRepository monitorStateRepository,
        DepositRepository depositRepository,
        WalletAuditService auditService,
        BlockchainProviderPool providerPool,
        BlockchainObservationConsensusService consensusService,
        BlockchainCanonicalBlockService canonicalBlockService,
        Clock clock
    ) {
        this(
            registry, depositService, networkRepository, monitorStateRepository,
            depositRepository, auditService, providerPool, consensusService,
            canonicalBlockService, clock, null
        );
    }

    @Autowired
    public ChainMonitorJob(
        BlockchainProviderRegistry registry,
        DepositService depositService,
        BlockchainNetworkRepository networkRepository,
        ChainMonitorStateRepository monitorStateRepository,
        DepositRepository depositRepository,
        WalletAuditService auditService,
        BlockchainProviderPool providerPool,
        BlockchainObservationConsensusService consensusService,
        BlockchainCanonicalBlockService canonicalBlockService,
        Clock clock,
        PlatformTransactionManager transactionManager
    ) {
        this.registry = registry;
        this.depositService = depositService;
        this.networkRepository = networkRepository;
        this.monitorStateRepository = monitorStateRepository;
        this.depositRepository = depositRepository;
        this.auditService = auditService;
        this.providerPool = providerPool;
        this.consensusService = consensusService;
        this.canonicalBlockService = canonicalBlockService;
        this.clock = clock;
        if (transactionManager != null) {
            this.transactionTemplate = new TransactionTemplate(transactionManager);
            this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        } else {
            this.transactionTemplate = null;
        }
    }

    @Scheduled(fixedDelay = 15000)
    public void pollNetworks() {
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(TrustedSystemActorAuthentication.chainMonitor());
        try {
            log.debug("Polling blockchain networks for new deposits...");
            List<BlockchainNetwork> activeNetworks = networkRepository.findAll().stream()
                .filter(BlockchainNetwork::depositEnabled)
                .filter(network -> registry.getProvider(network.networkCode()).isPresent())
                .toList();
            for (BlockchainNetwork network : activeNetworks) {
                if (transactionTemplate != null) {
                    transactionTemplate.executeWithoutResult(status -> pollNetwork(network));
                } else {
                    pollNetwork(network);
                }
            }
        } finally {
            if (previous == null) {
                SecurityContextHolder.clearContext();
            } else {
                SecurityContextHolder.getContext().setAuthentication(previous);
            }
        }
    }

    void pollNetwork(BlockchainNetwork network) {
        String networkCode = network.networkCode();
        try {
            BlockchainProvider provider = registry.getRequiredProvider(networkCode);
            provider.verifyExpectedChainId(network);

            long currentHeight = provider.getLatestBlockHeight();
            ChainMonitorState state = monitorStateRepository.findByNetworkCodeForUpdate(networkCode)
                .orElseGet(() -> monitorStateRepository.save(ChainMonitorState.start(
                    networkCode,
                    currentHeight,
                    clock.instant()
                )));

            if (state.deepReorgReviewRequired()) {
                log.error("Halting chain monitor polling for {} due to pending deepReorgReviewRequired flag", networkCode);
                return;
            }

            if (currentHeight < state.lastObservedBlockHeight()) {
                if (currentHeight < state.reorgCheckpointBlockHeight()) {
                    state.requireDeepReorgReview(clock.instant());
                    auditService.record(
                        WalletAuditEventType.CHAIN_MONITOR_UPDATED,
                        null,
                        "chain-monitor",
                        networkCode + ":deep-reorg-review-required:" + currentHeight
                    );
                }
                log.warn("Network {} reported lower height {} than previously observed {}; waiting for provider consistency",
                    networkCode, currentHeight, state.lastObservedBlockHeight());
                return;
            }

            long lastScannedBlock = state.scanCheckpointBlockHeight();
            long batchEndHeight = Math.min(currentHeight, lastScannedBlock + maxBlocksPerRun(network.networkFamily()));
            if (batchEndHeight > lastScannedBlock) {
                boolean reorgDetected = observeCanonicalBlocks(provider, networkCode, state, lastScannedBlock + 1, batchEndHeight);
                if (reorgDetected) {
                    return;
                }
                List<DetectedDeposit> deposits = provider.scanForDeposits(network, lastScannedBlock + 1, batchEndHeight);
                deposits.forEach(deposit -> depositService.detectDeposit(new DetectDepositCommand(
                    deposit.networkId(),
                    deposit.destinationAddress(),
                    deposit.txHash(),
                    deposit.outputIndex(),
                    deposit.amount()
                )));
            }

            updatePendingConfirmations(network, provider);

            long nextObservedHeight = Math.max(state.lastObservedBlockHeight(), batchEndHeight);
            long confirmedHeight = Math.max(0, nextObservedHeight - network.requiredConfirmations() + 1);
            long reorgCheckpointHeight = Math.max(0, nextObservedHeight - (network.requiredConfirmations() * 2L));
            state.advanceTo(nextObservedHeight, confirmedHeight, reorgCheckpointHeight, clock.instant());
            String successfulProviderId = providerPool.eligibleProvidersForExecution(networkCode).stream()
                .findFirst()
                .map(BlockchainProviderPool.RpcProviderState::id)
                .orElse(provider.networkId());
            state.recordSuccessfulScan(
                batchEndHeight,
                successfulProviderId,
                null,
                null,
                clock.instant()
            );
            canonicalBlockService.pruneOlderThan(networkCode, CANONICAL_BLOCK_RETENTION);
            auditService.record(
                WalletAuditEventType.CHAIN_MONITOR_UPDATED,
                null,
                "chain-monitor",
                networkCode + ":" + batchEndHeight
            );
        } catch (Exception exception) {
            log.error("Error polling network {}", networkCode, exception);
        }
    }

    private void updatePendingConfirmations(BlockchainNetwork network, BlockchainProvider provider) {
        Instant finalityCutoff = clock.instant().minus(finalityWindow(network.networkFamily()));
        depositRepository.findDepositsMonitoringWindow(network.networkCode(), finalityCutoff)
            .forEach(deposit -> updateDepositConfirmations(provider, deposit));
    }

    private boolean observeCanonicalBlocks(
        BlockchainProvider provider,
        String canonicalNetworkKey,
        ChainMonitorState state,
        long startBlock,
        long endBlock
    ) {
        if ("SOL".equals(provider.networkId())) {
            // Solana slots may be skipped cleanly; check boundary canonical slot only to avoid skipped-slot crash loops
            try {
                var result = canonicalBlockService.observe(provider.getCanonicalBlock(endBlock));
                if (result.reorgSuspected()) {
                    state.requireDeepReorgReview(clock.instant());
                    return true;
                }
            } catch (RuntimeException skippedSlot) {
                log.debug("Skipped/unavailable Solana boundary slot {}: {}", endBlock, skippedSlot.getMessage());
            }
            return false;
        }
        for (long height = startBlock; height <= endBlock; height++) {
            CanonicalBlockReference reference = provider.getCanonicalBlock(height);
            CanonicalBlockReference normalized = new CanonicalBlockReference(
                canonicalNetworkKey,
                reference.height(),
                reference.blockHash(),
                reference.parentHash()
            );
            BlockchainCanonicalBlockService.CanonicalBlockObservationResult result = canonicalBlockService.observe(normalized);
            if (result.reorgSuspected()) {
                state.requireDeepReorgReview(clock.instant());
                auditService.record(
                    WalletAuditEventType.DEEP_REORG_DETECTED,
                    null,
                    "chain-monitor",
                    canonicalNetworkKey + ":" + height + ":" + result.previousBlockHash() + "->" + result.currentBlockHash()
                );
                return true;
            }
        }
        return false;
    }

    private void updateDepositConfirmations(BlockchainProvider provider, Deposit deposit) {
        BlockchainObservationConsensus consensus = consensusService.establish(
            deposit.networkCode(),
            deposit.txHash(),
            "DEPOSIT_CONFIRMING"
        );
        if (!consensus.agreed()) {
            if (consensus.status() == BlockchainConsensusStatus.TRANSACTION_NOT_FOUND && deposit.confirmations() > 0) {
                depositService.updateConfirmations(new UpdateDepositConfirmationsCommand(deposit.id(), -1));
            } else if (consensus.status() == BlockchainConsensusStatus.ON_CHAIN_FAILED) {
                depositService.updateConfirmations(new UpdateDepositConfirmationsCommand(deposit.id(), -1));
            } else if (consensus.status() == BlockchainConsensusStatus.PROVIDER_DISAGREEMENT
                || consensus.status() == BlockchainConsensusStatus.INSUFFICIENT_PROVIDERS
                || consensus.status() == BlockchainConsensusStatus.REORG_SUSPECTED) {
                auditService.record(
                    WalletAuditEventType.DEPOSIT_CHAIN_REVIEW_REQUIRED,
                    deposit.id(),
                    "chain-monitor",
                    "blockchain consensus failed: " + consensus.status()
                );
            }
            return;
        }
        long confirmations = consensus.confirmations();
        int bounded = confirmations > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) confirmations;
        depositService.updateConfirmations(new UpdateDepositConfirmationsCommand(deposit.id(), bounded));
    }

    private static long maxBlocksPerRun(String networkFamily) {
        return switch (networkFamily == null ? "" : networkFamily.toUpperCase()) {
            case "BTC" -> 10L;
            case "ETH" -> 50L;
            case "SOL" -> 200L;
            default -> 25L;
        };
    }

    private static Duration finalityWindow(String networkFamily) {
        return switch (networkFamily == null ? "" : networkFamily.toUpperCase()) {
            case "BTC", "ETH" -> Duration.ofHours(2);
            case "SOL" -> Duration.ofMinutes(15);
            default -> Duration.ofHours(2);
        };
    }
}
