package com.helium.core.wallet.infrastructure.blockchain;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.helium.core.authuser.application.TrustedSystemActorAuthentication;
import com.helium.core.wallet.application.CustodyProvider;
import com.helium.core.wallet.application.CustodyProviderRouter;
import com.helium.core.wallet.application.EthereumEip1559SignatureAssembler;
import com.helium.core.wallet.application.SignedTransactionDraft;
import com.helium.core.wallet.application.SigningRequest;
import com.helium.core.wallet.application.SigningResult;
import com.helium.core.wallet.application.WalletAuditService;
import com.helium.core.wallet.domain.BlockchainBroadcast;
import com.helium.core.wallet.domain.CustodyKey;
import com.helium.core.wallet.domain.CustodyKeyStatus;
import com.helium.core.wallet.domain.SignedTransaction;
import com.helium.core.wallet.domain.UnsignedTransaction;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.infrastructure.BlockchainBroadcastRepository;
import com.helium.core.wallet.infrastructure.CustodyKeyRepository;
import com.helium.core.wallet.infrastructure.SignedTransactionRepository;
import com.helium.core.wallet.infrastructure.UnsignedTransactionRepository;
import com.helium.core.wallet.infrastructure.WithdrawalConfirmationRepository;
import com.helium.core.wallet.infrastructure.WithdrawalRepository;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "helium.wallet.stuck-monitor.enabled", havingValue = "true")
public class StuckTransactionMonitor {
    private static final Logger log = LoggerFactory.getLogger(StuckTransactionMonitor.class);
    private static final String MONITOR_ACTOR = "system:stuck-transaction-monitor";

    private final BlockchainBroadcastRepository broadcastRepository;
    private final WithdrawalConfirmationRepository confirmationRepository;
    private final WithdrawalRepository withdrawalRepository;
    private final UnsignedTransactionRepository unsignedTransactionRepository;
    private final SignedTransactionRepository signedTransactionRepository;
    private final CustodyKeyRepository custodyKeyRepository;
    private final CustodyProviderRouter custodyProviderRouter;
    private final EthereumEip1559SignatureAssembler ethereumAssembler;
    private final EthereumRpcClient ethereumRpcClient;
    private final ObjectMapper objectMapper;
    private final WalletAuditService auditService;
    private final Clock clock;
    private final Duration threshold;

    public StuckTransactionMonitor(
        BlockchainBroadcastRepository broadcastRepository,
        WithdrawalConfirmationRepository confirmationRepository,
        WalletAuditService auditService,
        Clock clock,
        @Value("${helium.wallet.stuck-monitor.threshold-minutes:60}") long thresholdMinutes
    ) {
        this(
            broadcastRepository, confirmationRepository, null, null, null, null, null,
            null, null, new ObjectMapper(), auditService, clock, thresholdMinutes
        );
    }

    @Autowired
    public StuckTransactionMonitor(
        BlockchainBroadcastRepository broadcastRepository,
        WithdrawalConfirmationRepository confirmationRepository,
        WithdrawalRepository withdrawalRepository,
        UnsignedTransactionRepository unsignedTransactionRepository,
        SignedTransactionRepository signedTransactionRepository,
        CustodyKeyRepository custodyKeyRepository,
        CustodyProviderRouter custodyProviderRouter,
        EthereumEip1559SignatureAssembler ethereumAssembler,
        EthereumRpcClient ethereumRpcClient,
        ObjectMapper objectMapper,
        WalletAuditService auditService,
        Clock clock,
        @Value("${helium.wallet.stuck-monitor.threshold-minutes:60}") long thresholdMinutes
    ) {
        this.broadcastRepository = broadcastRepository;
        this.confirmationRepository = confirmationRepository;
        this.withdrawalRepository = withdrawalRepository;
        this.unsignedTransactionRepository = unsignedTransactionRepository;
        this.signedTransactionRepository = signedTransactionRepository;
        this.custodyKeyRepository = custodyKeyRepository;
        this.custodyProviderRouter = custodyProviderRouter;
        this.ethereumAssembler = ethereumAssembler;
        this.ethereumRpcClient = ethereumRpcClient;
        this.objectMapper = objectMapper;
        this.auditService = auditService;
        this.clock = clock;
        this.threshold = Duration.ofMinutes(Math.max(1, thresholdMinutes));
    }

    @Scheduled(fixedDelayString = "${helium.wallet.stuck-monitor.poll-interval-ms:600000}")
    @Transactional
    public void monitorStuckTransactions() {
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(TrustedSystemActorAuthentication.chainMonitor());
        try {
            Instant cutoff = clock.instant().minus(threshold);
            List<BlockchainBroadcast> stuck = broadcastRepository.findStuckUnconfirmedBroadcasts(cutoff);
            for (BlockchainBroadcast broadcast : stuck) {
                String bumpedHash = tryAutoFeeBump(broadcast);
                String detail = bumpedHash != null
                    ? "stuck tx auto-replaced " + broadcast.txHash() + " -> " + bumpedHash
                    : "stuck transaction candidate " + broadcast.assetCode() + ":" + broadcast.txHash();
                auditService.record(
                    WalletAuditEventType.WITHDRAWAL_STUCK_TRANSACTION_DETECTED,
                    broadcast.withdrawalId(),
                    MONITOR_ACTOR,
                    detail
                );
                if (bumpedHash == null) {
                    log.warn("{} requires operator review or automated fee bump dependencies", detail);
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

    private String tryAutoFeeBump(BlockchainBroadcast stuckBroadcast) {
        if (withdrawalRepository == null || unsignedTransactionRepository == null || signedTransactionRepository == null
            || custodyKeyRepository == null || custodyProviderRouter == null || ethereumAssembler == null || ethereumRpcClient == null) {
            return null;
        }
        String network = stuckBroadcast.networkCode();
        if (!"ETH".equals(network) && !"USDT_ERC20".equals(network)) {
            return null;
        }
        try {
            UnsignedTransaction currentUnsigned = unsignedTransactionRepository.findByWithdrawalIdAndActiveTrue(stuckBroadcast.withdrawalId()).orElse(null);
            CustodyKey custodyKey = custodyKeyRepository.findByAssetCodeAndStatus("ETH", CustodyKeyStatus.ACTIVE).orElse(null);
            if (currentUnsigned == null || custodyKey == null) {
                return null;
            }
            CustodyProvider provider = custodyProviderRouter.requiredProvider(custodyKey.provider());
            ObjectNode json = (ObjectNode) objectMapper.readTree(currentUnsigned.serializedPayload());
            BigInteger oldMaxFee = new BigInteger(json.path("maxFeePerGas").asText());
            BigInteger oldPriority = new BigInteger(json.path("maxPriorityFeePerGas").asText());
            // Bump both fees by +20% (strictly exceeding Geth/Besu >=10% replacement rule)
            BigInteger newMaxFee = oldMaxFee.multiply(BigInteger.valueOf(120)).divide(BigInteger.valueOf(100));
            BigInteger newPriority = oldPriority.multiply(BigInteger.valueOf(120)).divide(BigInteger.valueOf(100));
            json.put("maxFeePerGas", newMaxFee.toString());
            json.put("maxPriorityFeePerGas", newPriority.toString());

            BigInteger gasLimit = new BigInteger(json.path("gasLimit").asText());
            BigDecimal nextFeeEth = new BigDecimal(gasLimit.multiply(newMaxFee)).movePointLeft(18);

            currentUnsigned.deactivate();
            unsignedTransactionRepository.save(currentUnsigned);
            signedTransactionRepository.findByWithdrawalIdAndActiveTrue(stuckBroadcast.withdrawalId()).ifPresent(s -> {
                s.deactivate();
                signedTransactionRepository.save(s);
            });
            unsignedTransactionRepository.flush();

            int nextAttempt = unsignedTransactionRepository.maxAttemptVersion(stuckBroadcast.withdrawalId()) + 1;
            UnsignedTransaction bumpedUnsigned = unsignedTransactionRepository.save(UnsignedTransaction.builtAttempt(
                currentUnsigned.withdrawalId(), nextAttempt, currentUnsigned.assetCode(), currentUnsigned.networkCode(),
                currentUnsigned.format(), currentUnsigned.builderVersion() + "-rbf",
                json.toString(), null, currentUnsigned.nonce(), null, null, nextFeeEth,
                "{\"rbfPreviousTx\":\"" + stuckBroadcast.txHash() + "\"}", clock.instant()
            ));

            SigningRequest request = ethereumAssembler.prepare(bumpedUnsigned, custodyKey);
            SigningResult signingResult = provider.sign(request);
            SignedTransactionDraft signedDraft = ethereumAssembler.assemble(bumpedUnsigned, signingResult, custodyKey);
            SignedTransaction bumpedSigned = signedTransactionRepository.save(SignedTransaction.recordAttempt(
                bumpedUnsigned.withdrawalId(), nextAttempt, bumpedUnsigned.id(), bumpedUnsigned.assetCode(),
                bumpedUnsigned.networkCode(), signedDraft.format(), signedDraft.serializedPayload(),
                signedDraft.signingDigest(), signedDraft.signature(), signingResult.custodyProvider(),
                custodyKey.keyAlias(), custodyKey.keyVersion(), custodyKey.algorithm(), clock.instant()
            ));

            Instant start = clock.instant();
            String newTxHash = ethereumRpcClient.sendRawTransaction(bumpedSigned.serializedPayload());
            stuckBroadcast.supersede("superseded by RBF " + newTxHash);
            broadcastRepository.save(stuckBroadcast);
            int attemptNum = broadcastRepository.countByWithdrawalId(stuckBroadcast.withdrawalId()) + 1;
            broadcastRepository.save(BlockchainBroadcast.broadcasted(
                bumpedUnsigned.withdrawalId(), bumpedSigned.id(), bumpedUnsigned.assetCode(), bumpedUnsigned.networkCode(),
                attemptNum, newTxHash, "ETHEREUM_JSON_RPC_RBF", "ethereum-rpc", null,
                Duration.between(start, clock.instant()).toMillis(), newTxHash, clock.instant()
            ));
            withdrawalRepository.findByIdForUpdate(stuckBroadcast.withdrawalId()).ifPresent(w -> w.replaceBroadcastTxHash(newTxHash, clock.instant()));
            return newTxHash;
        } catch (RuntimeException | java.io.IOException ex) {
            log.warn("Auto EIP-1559 fee bump failed for stuck tx {}: {}", stuckBroadcast.txHash(), ex.getMessage());
            return null;
        }
    }
}
