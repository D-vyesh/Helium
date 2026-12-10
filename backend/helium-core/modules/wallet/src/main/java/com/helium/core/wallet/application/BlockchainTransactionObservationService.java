package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.infrastructure.BlockchainNetworkRepository;
import com.helium.core.wallet.infrastructure.blockchain.BitcoinRpcClient;
import com.helium.core.wallet.infrastructure.blockchain.EthereumRpcClient;
import com.helium.core.wallet.infrastructure.blockchain.SolanaRpcClient;
import com.helium.core.wallet.infrastructure.rpc.CircuitBreakerClient;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class BlockchainTransactionObservationService {
    private final CircuitBreakerClient circuitBreaker;
    private final BitcoinRpcClient bitcoinRpcClient;
    private final EthereumRpcClient ethereumRpcClient;
    private final SolanaRpcClient solanaRpcClient;
    private final BlockchainNetworkRepository networkRepository;
    private final Clock clock;

    public BlockchainTransactionObservationService(
        CircuitBreakerClient circuitBreaker,
        BitcoinRpcClient bitcoinRpcClient,
        EthereumRpcClient ethereumRpcClient,
        SolanaRpcClient solanaRpcClient,
        Clock clock
    ) {
        this(circuitBreaker, bitcoinRpcClient, ethereumRpcClient, solanaRpcClient, null, clock);
    }

    @Autowired
    public BlockchainTransactionObservationService(
        CircuitBreakerClient circuitBreaker,
        BitcoinRpcClient bitcoinRpcClient,
        EthereumRpcClient ethereumRpcClient,
        SolanaRpcClient solanaRpcClient,
        BlockchainNetworkRepository networkRepository,
        Clock clock
    ) {
        this.circuitBreaker = circuitBreaker;
        this.bitcoinRpcClient = bitcoinRpcClient;
        this.ethereumRpcClient = ethereumRpcClient;
        this.solanaRpcClient = solanaRpcClient;
        this.networkRepository = networkRepository;
        this.clock = clock;
    }

    public List<BlockchainTransactionObservation> observe(String network, String transactionId) {
        String normalized = BlockchainNetwork.normalizeNetworkCode(network);
        String family = resolveFamily(normalized);
        Instant observedAt = clock.instant();
        return circuitBreaker.executeOnEligibleProviders(family, (providerId, nodeUrl) ->
            observeProvider(family, providerId, nodeUrl, transactionId, observedAt)
        ).stream()
            .map(result -> result.success()
                ? result.value()
                : failedObservation(normalized, transactionId, result.providerId(), result.failure(), observedAt))
            .toList();
    }

    private String resolveFamily(String networkCode) {
        if (networkRepository != null) {
            String family = networkRepository.findById(networkCode).map(BlockchainNetwork::networkFamily).orElse(null);
            if (family != null) {
                return family;
            }
        }
        if ("USDT_ERC20".equals(networkCode) || networkCode.startsWith("ETH")) {
            return "ETH";
        }
        if ("USDT_SPL".equals(networkCode) || networkCode.startsWith("SOL")) {
            return "SOL";
        }
        if (networkCode.startsWith("BTC")) {
            return "BTC";
        }
        return networkCode;
    }

    private BlockchainTransactionObservation observeProvider(
        String networkFamily,
        String providerId,
        String nodeUrl,
        String transactionId,
        Instant observedAt
    ) throws Exception {
        return switch (networkFamily) {
            case "BTC" -> bitcoinRpcClient.observeTransaction(nodeUrl, providerId, transactionId, observedAt);
            case "ETH" -> ethereumRpcClient.observeTransaction(nodeUrl, providerId, transactionId, observedAt);
            case "SOL" -> solanaRpcClient.observeTransaction(nodeUrl, providerId, transactionId, observedAt);
            default -> throw new IllegalArgumentException("Unsupported blockchain network for observation: " + networkFamily);
        };
    }

    private static BlockchainTransactionObservation failedObservation(
        String network,
        String transactionId,
        String providerId,
        RuntimeException failure,
        Instant observedAt
    ) {
        String message = failure == null || failure.getMessage() == null ? "RPC_ERROR" : failure.getMessage();
        return new BlockchainTransactionObservation(
            network,
            transactionId,
            providerId,
            false,
            false,
            null,
            null,
            null,
            "RPC_ERROR:" + message.substring(0, Math.min(120, message.length())),
            observedAt
        );
    }
}
