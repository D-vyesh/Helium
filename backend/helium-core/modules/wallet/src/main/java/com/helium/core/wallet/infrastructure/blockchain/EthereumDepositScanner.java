package com.helium.core.wallet.infrastructure.blockchain;

import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.domain.DepositAddress;
import com.helium.core.wallet.domain.DepositAddressStatus;
import com.helium.core.wallet.infrastructure.BlockchainNetworkRepository;
import com.helium.core.wallet.infrastructure.DepositAddressRepository;
import com.helium.core.wallet.infrastructure.rpc.CircuitBreakerClient;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameterNumber;
import org.web3j.protocol.core.methods.request.EthFilter;
import org.web3j.protocol.core.methods.response.EthBlock;
import org.web3j.protocol.core.methods.response.EthGetTransactionReceipt;
import org.web3j.protocol.core.methods.response.EthLog;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.protocol.http.HttpService;
import org.web3j.utils.Convert;
import org.web3j.utils.Numeric;

@Component
public class EthereumDepositScanner {
    private static final Logger log = LoggerFactory.getLogger(EthereumDepositScanner.class);
    private static final String NETWORK = "ETH";
    private static final String ASSET = "ETH";
    private static final String ERC20_TRANSFER_TOPIC =
        "0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef";

    private final CircuitBreakerClient circuitBreaker;
    private final DepositAddressRepository addressRepository;
    private final BlockchainNetworkRepository networkRepository;
    private final OkHttpClient sharedHttpClient;
    private final ConcurrentHashMap<String, Web3j> web3jClients = new ConcurrentHashMap<>();

    public EthereumDepositScanner(CircuitBreakerClient circuitBreaker, DepositAddressRepository addressRepository) {
        this(circuitBreaker, addressRepository, null);
    }

    @Autowired
    public EthereumDepositScanner(
        CircuitBreakerClient circuitBreaker,
        DepositAddressRepository addressRepository,
        BlockchainNetworkRepository networkRepository
    ) {
        this.circuitBreaker = circuitBreaker;
        this.addressRepository = addressRepository;
        this.networkRepository = networkRepository;
        this.sharedHttpClient = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build();
    }

    @PreDestroy
    public void shutdown() {
        web3jClients.values().forEach(Web3j::shutdown);
        web3jClients.clear();
        sharedHttpClient.dispatcher().executorService().shutdown();
        sharedHttpClient.connectionPool().evictAll();
    }

    public List<DetectedDeposit> scan(long startBlock, long endBlock) {
        return scan(NETWORK, startBlock, endBlock);
    }

    public List<DetectedDeposit> scan(String targetNetworkCode, long startBlock, long endBlock) {
        if (endBlock < startBlock) {
            return List.of();
        }
        String normalizedTarget = BlockchainNetwork.normalizeNetworkCode(targetNetworkCode);
        if (NETWORK.equals(normalizedTarget)) {
            return scanNativeEth(startBlock, endBlock);
        }
        if (networkRepository == null) {
            return List.of();
        }
        BlockchainNetwork tokenNetwork = networkRepository.findById(normalizedTarget).orElse(null);
        if (tokenNetwork == null || !tokenNetwork.isToken() || !tokenNetwork.depositEnabled()) {
            return List.of();
        }
        return scanErc20Token(tokenNetwork, startBlock, endBlock);
    }

    private List<DetectedDeposit> scanNativeEth(long startBlock, long endBlock) {
        Map<String, DepositAddress> addresses = activeAddressesFor(NETWORK, ASSET);
        if (addresses.isEmpty()) {
            log.debug("EthereumDepositScanner: no active ETH deposit addresses to scan");
            return List.of();
        }
        return circuitBreaker.executeWithFailover("ETH", nodeUrl -> {
            Web3j web3j = clientFor(nodeUrl);
            log.debug("EthereumDepositScanner: scanning native ETH transfers between {} and {} on node {}", startBlock, endBlock, nodeUrl);
            List<DetectedDeposit> detected = new ArrayList<>();
            for (long height = startBlock; height <= endBlock; height++) {
                detected.addAll(scanBlock(web3j, height, addresses));
            }
            return detected;
        });
    }

    private List<DetectedDeposit> scanErc20Token(BlockchainNetwork tokenNetwork, long startBlock, long endBlock) {
        Map<String, DepositAddress> addresses = activeAddressesFor(tokenNetwork.networkCode(), tokenNetwork.assetCode());
        if (addresses.isEmpty()) {
            return List.of();
        }
        String contract = normalizeAddress(tokenNetwork.tokenContractAddress());
        int decimals = tokenNetwork.tokenDecimals() == null ? 6 : tokenNetwork.tokenDecimals();
        if (contract == null) {
            return List.of();
        }
        return circuitBreaker.executeWithFailover("ETH", nodeUrl -> {
            Web3j web3j = clientFor(nodeUrl);
            EthFilter filter = new EthFilter(
                new DefaultBlockParameterNumber(BigInteger.valueOf(startBlock)),
                new DefaultBlockParameterNumber(BigInteger.valueOf(endBlock)),
                contract
            );
            filter.addSingleTopic(ERC20_TRANSFER_TOPIC);
            EthLog logsResponse = web3j.ethGetLogs(filter).send();
            if (logsResponse.hasError()) {
                throw new IllegalStateException("eth_getLogs failed: " + logsResponse.getError().getMessage());
            }
            List<DetectedDeposit> detected = new ArrayList<>();
            if (logsResponse.getLogs() == null) {
                return detected;
            }
            for (EthLog.LogResult<?> result : logsResponse.getLogs()) {
                Object obj = result.get();
                if (!(obj instanceof EthLog.LogObject logObj)) {
                    continue;
                }
                if (logObj.isRemoved() || logObj.getTopics() == null || logObj.getTopics().size() < 3) {
                    continue;
                }
                String toTopic = logObj.getTopics().get(2);
                String toAddress = extractAddressFromTopic(toTopic);
                DepositAddress matched = toAddress == null ? null : addresses.get(toAddress);
                if (matched == null) {
                    continue;
                }
                if (!isReceiptSuccess(web3j, logObj.getTransactionHash())) {
                    continue;
                }
                BigInteger rawValue = Numeric.toBigInt(logObj.getData());
                if (rawValue.signum() <= 0) {
                    continue;
                }
                BigDecimal amount = new BigDecimal(rawValue).movePointLeft(decimals).stripTrailingZeros();
                int logIndex = logObj.getLogIndex() == null ? 0 : logObj.getLogIndex().intValueExact();
                detected.add(new DetectedDeposit(
                    tokenNetwork.networkCode(),
                    logObj.getTransactionHash(),
                    logIndex,
                    amount,
                    tokenNetwork.assetCode(),
                    matched.address()
                ));
            }
            return detected;
        });
    }

    private List<DetectedDeposit> scanBlock(Web3j web3j, long height, Map<String, DepositAddress> addresses) throws java.io.IOException {
        EthBlock response = web3j.ethGetBlockByNumber(new DefaultBlockParameterNumber(BigInteger.valueOf(height)), true).send();
        if (response.hasError()) {
            throw new IllegalStateException("eth_getBlockByNumber failed: " + response.getError().getMessage());
        }
        EthBlock.Block block = response.getBlock();
        if (block == null || block.getTransactions() == null) {
            return List.of();
        }

        List<DetectedDeposit> detected = new ArrayList<>();
        for (EthBlock.TransactionResult<?> result : block.getTransactions()) {
            Object transaction = result.get();
            if (!(transaction instanceof EthBlock.TransactionObject tx)) {
                continue;
            }
            String to = normalizeAddress(tx.getTo());
            if (to == null || !addresses.containsKey(to)) {
                continue;
            }
            BigInteger value = tx.getValue();
            if (value == null || value.signum() <= 0) {
                continue;
            }
            if (!isReceiptSuccess(web3j, tx.getHash())) {
                continue;
            }
            int outputIndex = tx.getTransactionIndex() == null ? 0 : tx.getTransactionIndex().intValueExact();
            BigDecimal amount = Convert.fromWei(new BigDecimal(value), Convert.Unit.ETHER).stripTrailingZeros();
            detected.add(new DetectedDeposit(NETWORK, tx.getHash(), outputIndex, amount, ASSET, addresses.get(to).address()));
        }
        return detected;
    }

    private boolean isReceiptSuccess(Web3j web3j, String txHash) throws java.io.IOException {
        EthGetTransactionReceipt receiptResponse = web3j.ethGetTransactionReceipt(txHash).send();
        if (receiptResponse.hasError()) {
            throw new IllegalStateException("eth_getTransactionReceipt failed: " + receiptResponse.getError().getMessage());
        }
        TransactionReceipt receipt = receiptResponse.getTransactionReceipt().orElse(null);
        return receipt != null && !"0x0".equalsIgnoreCase(receipt.getStatus());
    }

    private Web3j clientFor(String nodeUrl) {
        return web3jClients.computeIfAbsent(nodeUrl, url -> Web3j.build(new HttpService(url, sharedHttpClient, false)));
    }

    private Map<String, DepositAddress> activeAddressesFor(String networkCode, String assetCode) {
        return addressRepository.findAllByNetworkCodeAndStatus(networkCode, DepositAddressStatus.ACTIVE).stream()
            .filter(address -> assetCode.equals(address.assetCode()))
            .collect(Collectors.toMap(address -> normalizeAddress(address.address()), Function.identity(), (left, right) -> left));
    }

    private static String extractAddressFromTopic(String topic) {
        if (topic == null || topic.length() < 42) {
            return null;
        }
        String clean = Numeric.cleanHexPrefix(topic);
        if (clean.length() < 40) {
            return null;
        }
        return ("0x" + clean.substring(clean.length() - 40)).toLowerCase(Locale.ROOT);
    }

    private static String normalizeAddress(String address) {
        if (address == null || address.isBlank()) {
            return null;
        }
        return address.trim().toLowerCase(Locale.ROOT);
    }
}
