package com.helium.core.wallet.application;

import com.helium.core.ledger.application.LedgerAccountView;
import com.helium.core.ledger.application.LedgerPostingCommand;
import com.helium.core.ledger.application.LedgerPostingPort;
import com.helium.core.ledger.application.PostingLineCommand;
import com.helium.core.ledger.domain.AuditMetadata;
import com.helium.core.ledger.domain.LedgerTransactionType;
import com.helium.core.ledger.domain.PostingDirection;
import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.domain.CustodyKey;
import com.helium.core.wallet.domain.CustodyKeyStatus;
import com.helium.core.wallet.domain.Deposit;
import com.helium.core.wallet.domain.DepositAddress;
import com.helium.core.wallet.domain.EthNonceLease;
import com.helium.core.wallet.domain.GasTopup;
import com.helium.core.wallet.domain.HotColdPolicy;
import com.helium.core.wallet.domain.SigningAlgorithm;
import com.helium.core.wallet.domain.SweepBatch;
import com.helium.core.wallet.domain.SweepItem;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.infrastructure.BlockchainNetworkRepository;
import com.helium.core.wallet.infrastructure.CustodyKeyRepository;
import com.helium.core.wallet.infrastructure.DepositAddressRepository;
import com.helium.core.wallet.infrastructure.DepositRepository;
import com.helium.core.wallet.infrastructure.EthNonceLeaseRepository;
import com.helium.core.wallet.infrastructure.GasTopupRepository;
import com.helium.core.wallet.infrastructure.HotColdPolicyRepository;
import com.helium.core.wallet.infrastructure.SweepBatchRepository;
import com.helium.core.wallet.infrastructure.SweepItemRepository;
import com.helium.core.wallet.infrastructure.blockchain.EthereumRpcClient;
import com.helium.core.wallet.infrastructure.blockchain.SolanaRpcClient;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bitcoinj.core.Base58;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.generated.Uint256;
import org.web3j.crypto.RawTransaction;
import org.web3j.crypto.Sign;
import org.web3j.crypto.TransactionEncoder;
import org.web3j.utils.Convert;
import org.web3j.utils.Numeric;

/**
 * Consolidates confirmed user deposit addresses into configured hot custody addresses
 * and dispatches ETH gas topups where needed for ERC-20 token sweeps.
 */
@Service
public class DepositSweepService {
    private static final Logger log = LoggerFactory.getLogger(DepositSweepService.class);
    private static final String SWEEP_ACTOR = "system:deposit-sweeper";
    private static final BigInteger ERC20_SWEEP_GAS_LIMIT = BigInteger.valueOf(75_000L);
    private static final BigInteger NATIVE_ETH_SWEEP_GAS_LIMIT = BigInteger.valueOf(21_000L);

    private final BlockchainNetworkRepository networkRepository;
    private final HotColdPolicyRepository policyRepository;
    private final DepositRepository depositRepository;
    private final DepositAddressRepository depositAddressRepository;
    private final SweepBatchRepository sweepBatchRepository;
    private final SweepItemRepository sweepItemRepository;
    private final GasTopupRepository gasTopupRepository;
    private final CustodyKeyRepository custodyKeyRepository;
    private final CustodyProviderRouter custodyProviderRouter;
    private final EthereumRpcClient ethereumRpcClient;
    private final SolanaRpcClient solanaRpcClient;
    private final WalletLedgerAccounts ledgerAccounts;
    private final LedgerPostingPort ledgerPostingPort;
    private final WalletAuditService auditService;
    private final EthereumNonceAllocator nonceAllocator;
    private final EthNonceLeaseRepository ethNonceLeaseRepository;
    private final Clock clock;
    private final String ethCustodyAddress;

    public DepositSweepService(
        BlockchainNetworkRepository networkRepository,
        HotColdPolicyRepository policyRepository,
        DepositRepository depositRepository,
        DepositAddressRepository depositAddressRepository,
        SweepBatchRepository sweepBatchRepository,
        SweepItemRepository sweepItemRepository,
        GasTopupRepository gasTopupRepository,
        CustodyKeyRepository custodyKeyRepository,
        CustodyProviderRouter custodyProviderRouter,
        EthereumRpcClient ethereumRpcClient,
        SolanaRpcClient solanaRpcClient,
        WalletLedgerAccounts ledgerAccounts,
        LedgerPostingPort ledgerPostingPort,
        WalletAuditService auditService,
        Clock clock,
        @Value("${helium.wallet.custody.eth.from-address:}") String ethCustodyAddress
    ) {
        this(
            networkRepository, policyRepository, depositRepository, depositAddressRepository,
            sweepBatchRepository, sweepItemRepository, gasTopupRepository, custodyKeyRepository,
            custodyProviderRouter, ethereumRpcClient, solanaRpcClient, ledgerAccounts,
            ledgerPostingPort, auditService, null, null, clock, ethCustodyAddress
        );
    }

    @Autowired
    public DepositSweepService(
        BlockchainNetworkRepository networkRepository,
        HotColdPolicyRepository policyRepository,
        DepositRepository depositRepository,
        DepositAddressRepository depositAddressRepository,
        SweepBatchRepository sweepBatchRepository,
        SweepItemRepository sweepItemRepository,
        GasTopupRepository gasTopupRepository,
        CustodyKeyRepository custodyKeyRepository,
        CustodyProviderRouter custodyProviderRouter,
        EthereumRpcClient ethereumRpcClient,
        SolanaRpcClient solanaRpcClient,
        WalletLedgerAccounts ledgerAccounts,
        LedgerPostingPort ledgerPostingPort,
        WalletAuditService auditService,
        EthereumNonceAllocator nonceAllocator,
        EthNonceLeaseRepository ethNonceLeaseRepository,
        Clock clock,
        @Value("${helium.wallet.custody.eth.from-address:}") String ethCustodyAddress
    ) {
        this.networkRepository = networkRepository;
        this.policyRepository = policyRepository;
        this.depositRepository = depositRepository;
        this.depositAddressRepository = depositAddressRepository;
        this.sweepBatchRepository = sweepBatchRepository;
        this.sweepItemRepository = sweepItemRepository;
        this.gasTopupRepository = gasTopupRepository;
        this.custodyKeyRepository = custodyKeyRepository;
        this.custodyProviderRouter = custodyProviderRouter;
        this.ethereumRpcClient = ethereumRpcClient;
        this.solanaRpcClient = solanaRpcClient;
        this.ledgerAccounts = ledgerAccounts;
        this.ledgerPostingPort = ledgerPostingPort;
        this.auditService = auditService;
        this.nonceAllocator = nonceAllocator;
        this.ethNonceLeaseRepository = ethNonceLeaseRepository;
        this.clock = clock;
        this.ethCustodyAddress = ethCustodyAddress == null ? "" : ethCustodyAddress.trim();
    }

    @Transactional
    public void sweepEligibleDeposits() {
        for (BlockchainNetwork network : networkRepository.findAll()) {
            if (!network.sweepEnabled()) {
                continue;
            }
            HotColdPolicy policy = policyRepository.findByAssetCodeAndNetworkCode(network.assetCode(), network.networkCode())
                .filter(HotColdPolicy::sweepEnabled)
                .orElse(null);
            if (policy == null) {
                continue;
            }
            try {
                sweepNetwork(network, policy);
            } catch (RuntimeException ex) {
                log.warn("Sweep cycle skipped for {}: {}", network.networkCode(), ex.getMessage());
            }
        }
        reconcilePendingBatches();
    }

    private void sweepNetwork(BlockchainNetwork network, HotColdPolicy policy) {
        List<Deposit> unswept = depositRepository.findUnsweptPostedDeposits(network.networkCode());
        if (unswept.isEmpty()) {
            return;
        }
        Map<UUID, List<Deposit>> byAddress = new LinkedHashMap<>();
        for (Deposit deposit : unswept) {
            byAddress.computeIfAbsent(deposit.depositAddressId(), ignored -> new ArrayList<>()).add(deposit);
        }
        for (Map.Entry<UUID, List<Deposit>> entry : byAddress.entrySet()) {
            DepositAddress sourceAddress = depositAddressRepository.findById(entry.getKey()).orElse(null);
            if (sourceAddress == null) {
                continue;
            }
            BigDecimal totalAmount = entry.getValue().stream()
                .map(Deposit::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (totalAmount.compareTo(network.minSweepAmount()) < 0) {
                continue;
            }
            if ("BTC".equals(network.networkFamily())) {
                // In BTC watch/hot descriptor setups, incoming deposits share the hot wallet UTXO set.
                // Record a consolidated sweep batch only when explicitly moving out of a segregated address.
                if (policy.hotAddress().equalsIgnoreCase(sourceAddress.address())) {
                    recordVirtualConsolidation(network, policy, sourceAddress, entry.getValue(), totalAmount);
                }
                continue;
            }
            if ("ETH".equals(network.networkFamily())) {
                sweepEvmAddress(network, policy, sourceAddress, entry.getValue(), totalAmount);
            }
        }
    }

    private void recordVirtualConsolidation(
        BlockchainNetwork network,
        HotColdPolicy policy,
        DepositAddress sourceAddress,
        List<Deposit> deposits,
        BigDecimal totalAmount
    ) {
        SweepBatch batch = sweepBatchRepository.save(SweepBatch.start(
            network.assetCode(), network.networkCode(), policy.hotAddress(), totalAmount, clock.instant()
        ));
        for (Deposit deposit : deposits) {
            SweepItem item = sweepItemRepository.save(SweepItem.create(batch.id(), deposit.id(), sourceAddress.address(), deposit.amount()));
            item.markSwept();
        }
        batch.markConfirmed(BigDecimal.ZERO, clock.instant());
        postSweepLedger(network, batch.id(), totalAmount, BigDecimal.ZERO, "hot-wallet UTXO consolidation");
    }

    private void sweepEvmAddress(
        BlockchainNetwork network,
        HotColdPolicy policy,
        DepositAddress sourceAddress,
        List<Deposit> deposits,
        BigDecimal totalAmount
    ) {
        if (policy.hotAddress().equalsIgnoreCase(sourceAddress.address())) {
            recordVirtualConsolidation(network, policy, sourceAddress, deposits, totalAmount);
            return;
        }
        CustodyKey hotKey = custodyKeyRepository.findByAssetCodeAndStatus(network.assetCode(), CustodyKeyStatus.ACTIVE)
            .or(() -> custodyKeyRepository.findByAssetCodeAndStatus("ETH", CustodyKeyStatus.ACTIVE))
            .orElse(null);
        if (hotKey == null) {
            return;
        }
        String depositKeyAlias = sourceAddress.keyAlias();
        if ((depositKeyAlias == null || depositKeyAlias.isBlank()) && sourceAddress.derivationIndex() != null) {
            depositKeyAlias = hotKey.keyAlias() + "/deposit/" + sourceAddress.derivationIndex();
        }
        if (depositKeyAlias == null || depositKeyAlias.isBlank()) {
            log.debug("Skipping ETH sweep for {} — no custody keyAlias / derivationIndex recorded", sourceAddress.address());
            return;
        }
        String signerProviderName = sourceAddress.custodyProvider() != null ? sourceAddress.custodyProvider() : hotKey.provider();
        CustodyProvider custodyProvider = custodyProviderRouter.requiredProvider(signerProviderName);
        if (!custodyProvider.isHealthy()) {
            return;
        }

        if (network.isToken()) {
            BigInteger tokenDecimalsFactor = BigInteger.TEN.pow(network.tokenDecimals() == null ? 6 : network.tokenDecimals());
            BigInteger tokenRawAmount = ethereumRpcClient.getErc20BalanceRaw(network.tokenContractAddress(), sourceAddress.address());
            if (tokenRawAmount.signum() <= 0) {
                return;
            }
            EthereumRpcClient.Eip1559BuildData feeData = ethereumRpcClient.transactionData(
                sourceAddress.address(), network.tokenContractAddress(), BigInteger.ZERO
            );
            BigInteger requiredGasWei = feeData.maxFeePerGas().multiply(ERC20_SWEEP_GAS_LIMIT);
            BigInteger currentEthWei = ethereumRpcClient.getBalanceWei(sourceAddress.address());
            if (currentEthWei.compareTo(requiredGasWei) < 0) {
                dispatchEthGasTopupIfNeeded(network, sourceAddress.address(), requiredGasWei.subtract(currentEthWei), hotKey, custodyProvider);
                return;
            }
            Function fn = new Function(
                "transfer",
                List.of(new Address(policy.hotAddress()), new Uint256(tokenRawAmount)),
                List.of()
            );
            String calldata = FunctionEncoder.encode(fn);
            RawTransaction tx = RawTransaction.createTransaction(
                feeData.chainId().longValueExact(),
                feeData.nonce(),
                ERC20_SWEEP_GAS_LIMIT,
                network.tokenContractAddress(),
                BigInteger.ZERO,
                calldata,
                feeData.maxPriorityFeePerGas(),
                feeData.maxFeePerGas()
            );
            BigDecimal sweepAmountHuman = new BigDecimal(tokenRawAmount).divide(new BigDecimal(tokenDecimalsFactor));
            broadcastEvmSweep(network, policy, sourceAddress, deposits, sweepAmountHuman, tx, depositKeyAlias, hotKey.keyVersion(), custodyProvider, signerProviderName);
            return;
        }

        BigInteger balanceWei = ethereumRpcClient.getBalanceWei(sourceAddress.address());
        EthereumRpcClient.Eip1559BuildData feeData = ethereumRpcClient.transactionData(
            sourceAddress.address(), policy.hotAddress(), BigInteger.ONE
        );
        BigInteger maxGasCost = feeData.maxFeePerGas().multiply(NATIVE_ETH_SWEEP_GAS_LIMIT);
        if (balanceWei.compareTo(maxGasCost) <= 0) {
            return;
        }
        BigInteger sendWei = balanceWei.subtract(maxGasCost);
        RawTransaction tx = RawTransaction.createEtherTransaction(
            feeData.chainId().longValueExact(),
            feeData.nonce(),
            NATIVE_ETH_SWEEP_GAS_LIMIT,
            policy.hotAddress(),
            sendWei,
            feeData.maxPriorityFeePerGas(),
            feeData.maxFeePerGas()
        );
        BigDecimal sweepEth = Convert.fromWei(new BigDecimal(sendWei), Convert.Unit.ETHER);
        broadcastEvmSweep(network, policy, sourceAddress, deposits, sweepEth, tx, depositKeyAlias, hotKey.keyVersion(), custodyProvider, signerProviderName);
    }

    private void dispatchEthGasTopupIfNeeded(
        BlockchainNetwork network,
        String targetAddress,
        BigInteger missingWei,
        CustodyKey hotKey,
        CustodyProvider custodyProvider
    ) {
        if (ethCustodyAddress.isBlank()) {
            return;
        }
        var existingTopups = gasTopupRepository.findAllByNetworkCodeAndDestinationAddressAndStatusIn(
            network.networkCode(), targetAddress, List.of("PENDING", "BROADCASTED")
        );
        if (!existingTopups.isEmpty()) {
            return;
        }
        BigInteger topupWei = missingWei.multiply(BigInteger.valueOf(120)).divide(BigInteger.valueOf(100));
        BigDecimal topupEth = Convert.fromWei(new BigDecimal(topupWei), Convert.Unit.ETHER);
        GasTopup topup = gasTopupRepository.save(GasTopup.pending(
            network.networkCode(), ethCustodyAddress, targetAddress, "ETH", topupEth, clock.instant()
        ));
        try {
            EthereumRpcClient.Eip1559BuildData feeData = ethereumRpcClient.transactionData(ethCustodyAddress, targetAddress, topupWei);
            BigInteger nonce = nonceAllocator != null
                ? nonceAllocator.allocateSweepNonce(ethCustodyAddress, feeData.chainId().longValueExact(), topup.id(), feeData.nonce())
                : feeData.nonce();
            RawTransaction tx = RawTransaction.createEtherTransaction(
                feeData.chainId().longValueExact(),
                nonce,
                NATIVE_ETH_SWEEP_GAS_LIMIT,
                targetAddress,
                topupWei,
                feeData.maxPriorityFeePerGas(),
                feeData.maxFeePerGas()
            );
            byte[] encoded = TransactionEncoder.encode(tx);
            byte[] digest = org.web3j.crypto.Hash.sha3(encoded);
            String digestHex = Numeric.toHexStringNoPrefix(digest);
            String payloadB64 = java.util.Base64.getEncoder().encodeToString(digest);
            SigningResult sig = custodyProvider.sign(new SigningRequest(
                "ETH", topup.id(), Numeric.toHexString(encoded), digestHex, payloadB64,
                hotKey.keyAlias(), hotKey.keyVersion(), SigningAlgorithm.SECP256K1_ECDSA, "{\"format\":\"EIP1559_GAS_TOPUP\"}"
            ));
            Sign.SignatureData signatureData = EthereumEip1559SignatureAssembler.assembleSignatureData(
                sig.signature(), digest, ethCustodyAddress
            );
            byte[] signedTx = EthereumEip1559SignatureAssembler.rlpEncodeSignedEip1559(tx, signatureData);
            String txHash = ethereumRpcClient.sendRawTransaction(Numeric.toHexString(signedTx));
            markSweepNonceBroadcasted(topup.id(), txHash);
            topup.markBroadcasted(txHash);
            auditService.record(WalletAuditEventType.GAS_TOPUP_SENT, topup.id(), SWEEP_ACTOR, txHash);
        } catch (RuntimeException ex) {
            releaseSweepNonce(topup.id());
            topup.markFailed(ex.getMessage() == null ? "gas topup failed" : ex.getMessage());
        }
    }

    private void broadcastEvmSweep(
        BlockchainNetwork network,
        HotColdPolicy policy,
        DepositAddress sourceAddress,
        List<Deposit> deposits,
        BigDecimal sweepAmount,
        RawTransaction tx,
        String keyAlias,
        String keyVersion,
        CustodyProvider custodyProvider,
        String providerName
    ) {
        SweepBatch batch = sweepBatchRepository.save(SweepBatch.start(
            network.assetCode(), network.networkCode(), policy.hotAddress(), sweepAmount, clock.instant()
        ));
        List<SweepItem> items = deposits.stream()
            .map(d -> sweepItemRepository.save(SweepItem.create(batch.id(), d.id(), sourceAddress.address(), d.amount())))
            .toList();
        try {
            byte[] encoded = TransactionEncoder.encode(tx);
            byte[] digest = org.web3j.crypto.Hash.sha3(encoded);
            String digestHex = Numeric.toHexStringNoPrefix(digest);
            String payloadB64 = java.util.Base64.getEncoder().encodeToString(digest);
            SigningResult sig = custodyProvider.sign(new SigningRequest(
                network.assetCode(), batch.id(), Numeric.toHexString(encoded), digestHex, payloadB64,
                keyAlias, keyVersion, SigningAlgorithm.SECP256K1_ECDSA,
                "{\"format\":\"" + (network.isToken() ? "ERC20_EIP1559_JSON" : "EIP1559_JSON") + "\"}"
            ));
            Sign.SignatureData signatureData = EthereumEip1559SignatureAssembler.assembleSignatureData(
                sig.signature(), digest, sourceAddress.address()
            );
            byte[] signedRaw = EthereumEip1559SignatureAssembler.rlpEncodeSignedEip1559(tx, signatureData);
            String txHash = ethereumRpcClient.sendRawTransaction(Numeric.toHexString(signedRaw));
            batch.markBroadcasted(txHash, null, clock.instant());
            items.forEach(SweepItem::markSwept);
            auditService.record(WalletAuditEventType.DEPOSIT_SWEPT, batch.id(), SWEEP_ACTOR, txHash);
        } catch (RuntimeException ex) {
            batch.markFailed(ex.getMessage() == null ? providerName + " sweep failed" : ex.getMessage());
            items.forEach(SweepItem::markFailed);
        }
    }

    private void reconcilePendingBatches() {
        for (SweepBatch batch : sweepBatchRepository.findAllByStatusOrderByCreatedAtAsc("BROADCASTED")) {
            try {
                long confirmations = "SOL".equalsIgnoreCase(batch.networkCode()) || "USDT_SPL".equalsIgnoreCase(batch.networkCode())
                    ? solanaRpcClient.getConfirmations(batch.txHash())
                    : ethereumRpcClient.getConfirmations(batch.txHash());
                if (confirmations >= 1) {
                    batch.markConfirmed(batch.gasFeePaid(), clock.instant());
                    BlockchainNetwork network = networkRepository.findById(batch.networkCode()).orElse(null);
                    if (network != null) {
                        postSweepLedger(network, batch.id(), batch.totalAmount(), batch.gasFeePaid(), "on-chain sweep confirmed");
                    }
                }
            } catch (RuntimeException ex) {
                log.debug("Sweep batch {} confirmation poll deferred: {}", batch.id(), ex.getMessage());
            }
        }
        for (GasTopup topup : gasTopupRepository.findAll().stream().filter(t -> "BROADCASTED".equals(t.status())).toList()) {
            try {
                long confirmations = ethereumRpcClient.getConfirmations(topup.txHash());
                if (confirmations >= 1) {
                    topup.markConfirmed(clock.instant());
                    confirmSweepNonce(topup.id(), topup.txHash());
                }
            } catch (RuntimeException ignored) {
                // retry on next cycle
            }
        }
    }

    private void markSweepNonceBroadcasted(UUID sweepBatchId, String txHash) {
        if (ethNonceLeaseRepository == null) {
            return;
        }
        ethNonceLeaseRepository.findFirstBySweepBatchIdAndStatusInOrderByLeasedAtDesc(sweepBatchId, List.of("LEASED"))
            .ifPresent(lease -> {
                lease.markBroadcasted(txHash);
                ethNonceLeaseRepository.save(lease);
            });
    }

    private void releaseSweepNonce(UUID sweepBatchId) {
        if (ethNonceLeaseRepository == null) {
            return;
        }
        ethNonceLeaseRepository.findFirstBySweepBatchIdAndStatusInOrderByLeasedAtDesc(sweepBatchId, List.of("LEASED"))
            .ifPresent(lease -> {
                lease.markReleased(clock.instant());
                ethNonceLeaseRepository.save(lease);
            });
    }

    private void confirmSweepNonce(UUID sweepBatchId, String txHash) {
        if (ethNonceLeaseRepository == null) {
            return;
        }
        ethNonceLeaseRepository.findFirstBySweepBatchIdAndStatusInOrderByLeasedAtDesc(sweepBatchId, List.of("BROADCASTED", "LEASED"))
            .or(() -> txHash == null ? java.util.Optional.empty()
                : ethNonceLeaseRepository.findFirstByTxHashAndStatusInOrderByLeasedAtDesc(txHash, List.of("BROADCASTED", "LEASED")))
            .ifPresent(lease -> {
                lease.markConfirmed(clock.instant());
                ethNonceLeaseRepository.save(lease);
            });
    }

    private void postSweepLedger(
        BlockchainNetwork network,
        UUID batchId,
        BigDecimal totalAmount,
        BigDecimal gasFeePaid,
        String reason
    ) {
        LedgerAccountView external = ledgerAccounts.external(network.networkCode(), network.assetCode());
        LedgerAccountView hotWallet = ledgerAccounts.hotWallet(network.networkCode(), network.assetCode());
        String businessRef = "wallet:sweep:" + batchId;
        ledgerPostingPort.post(new LedgerPostingCommand(
            LedgerTransactionType.INTERNAL_TRANSFER,
            businessRef,
            businessRef,
            "deposit sweep to hot wallet",
            AuditMetadata.of(SWEEP_ACTOR, "wallet", businessRef, batchId.toString(), reason),
            List.of(
                new PostingLineCommand(hotWallet.accountId(), PostingDirection.DEBIT, totalAmount),
                new PostingLineCommand(external.accountId(), PostingDirection.CREDIT, totalAmount)
            )
        ));
        if (gasFeePaid != null && gasFeePaid.signum() > 0) {
            String nativeGasAsset = network.networkFamily();
            LedgerAccountView gasAccount = ledgerAccounts.gasExpense(network.networkCode(), nativeGasAsset);
            LedgerAccountView gasSource = ledgerAccounts.hotWallet(nativeGasAsset, nativeGasAsset);
            String gasRef = "wallet:sweep-gas:" + batchId;
            ledgerPostingPort.post(new LedgerPostingCommand(
                LedgerTransactionType.FEE,
                gasRef,
                gasRef,
                "gas spent for deposit sweep",
                AuditMetadata.of(SWEEP_ACTOR, "wallet", gasRef, batchId.toString(), reason),
                List.of(
                    new PostingLineCommand(gasAccount.accountId(), PostingDirection.DEBIT, gasFeePaid),
                    new PostingLineCommand(gasSource.accountId(), PostingDirection.CREDIT, gasFeePaid)
                )
            ));
        }
    }
}
