package com.helium.core.wallet.infrastructure.blockchain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.wallet.application.BlockchainTransactionObservation;
import com.helium.core.wallet.infrastructure.rpc.CircuitBreakerClient;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.web3j.utils.Numeric;

/** RPC-only EIP-1559 data source. It neither signs nor submits transactions. */
@Component
public class EthereumRpcClient {
    private final CircuitBreakerClient circuitBreaker;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public EthereumRpcClient(CircuitBreakerClient circuitBreaker, ObjectMapper objectMapper) {
        this.circuitBreaker = circuitBreaker;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    public Eip1559BuildData transactionData(String from, String to, BigInteger valueWei) {
        return transactionData(from, to, valueWei, "0x", com.helium.core.wallet.application.FeeTier.MEDIUM);
    }

    public Eip1559BuildData transactionData(
        String from,
        String to,
        BigInteger valueWei,
        String dataHex,
        com.helium.core.wallet.application.FeeTier feeTier
    ) {
        int percentile = switch (feeTier == null ? com.helium.core.wallet.application.FeeTier.MEDIUM : feeTier) {
            case SLOW -> 20;
            case FAST -> 85;
            case MEDIUM -> 50;
        };
        String calldata = (dataHex == null || dataHex.isBlank()) ? "0x" : dataHex;
        return circuitBreaker.executeWithHedging("ETH", nodeUrl -> {
            BigInteger chainId = quantity(rpc(nodeUrl, "eth_chainId", List.of()));
            BigInteger nonce = quantity(rpc(nodeUrl, "eth_getTransactionCount", List.of(from, "pending")));
            JsonNode feeHistory = rpc(nodeUrl, "eth_feeHistory", List.of("0x5", "latest", List.of(percentile)));
            JsonNode baseFees = feeHistory.path("baseFeePerGas");
            if (!baseFees.isArray() || baseFees.isEmpty()) {
                throw new IllegalStateException("eth_feeHistory returned no base fee");
            }
            BigInteger baseFee = quantity(baseFees.path(baseFees.size() - 1));
            BigInteger priorityFee = extractPriorityFee(nodeUrl, feeHistory, percentile);
            BigInteger maxFee = baseFee.multiply(BigInteger.TWO).add(priorityFee);
            JsonNode gas = rpc(nodeUrl, "eth_estimateGas", List.of(Map.of(
                "from", from,
                "to", to,
                "value", hex(valueWei),
                "data", calldata
            )));
            BigInteger rawGas = quantity(gas);
            BigInteger buffered = rawGas.multiply(BigInteger.valueOf(120)).divide(BigInteger.valueOf(100));
            BigInteger minFloor = "0x".equalsIgnoreCase(calldata) ? BigInteger.valueOf(21_000L) : BigInteger.valueOf(75_000L);
            BigInteger gasLimit = buffered.max(minFloor);
            return new Eip1559BuildData(chainId, nonce, gasLimit, maxFee, priorityFee);
        }, 2_000);
    }

    private BigInteger extractPriorityFee(String nodeUrl, JsonNode feeHistory, int percentile) throws Exception {
        JsonNode rewards = feeHistory.path("reward");
        if (rewards.isArray() && !rewards.isEmpty()) {
            BigInteger sum = BigInteger.ZERO;
            int count = 0;
            for (JsonNode blockRewards : rewards) {
                if (blockRewards.isArray() && !blockRewards.isEmpty()) {
                    sum = sum.add(quantity(blockRewards.path(0)));
                    count++;
                }
            }
            if (count > 0 && sum.signum() > 0) {
                BigInteger avg = sum.divide(BigInteger.valueOf(count));
                if (percentile >= 80) {
                    return avg.multiply(BigInteger.valueOf(125)).divide(BigInteger.valueOf(100));
                }
                return avg;
            }
        }
        return quantity(rpc(nodeUrl, "eth_maxPriorityFeePerGas", List.of()));
    }

    public BigInteger getBalanceWei(String address) {
        return circuitBreaker.executeWithHedging("ETH", nodeUrl ->
            quantity(rpc(nodeUrl, "eth_getBalance", List.of(address, "pending"))), 1_000);
    }

    public BigInteger getChainId() {
        return circuitBreaker.executeWithHedging("ETH", nodeUrl ->
            quantity(rpc(nodeUrl, "eth_chainId", List.of())), 1_000);
    }

    public long getLatestBlockHeight() {
        return circuitBreaker.executeLatestBlockWithHedging("ETH", nodeUrl ->
            quantity(rpc(nodeUrl, "eth_blockNumber", List.of())).longValueExact(), 1_000);
    }

    public void verifyChainIdentity(String expectedChainId) {
        if (expectedChainId == null || expectedChainId.isBlank()) {
            return;
        }
        BigInteger expected = expectedChainId.trim().startsWith("0x")
            ? new BigInteger(expectedChainId.trim().substring(2), 16)
            : new BigInteger(expectedChainId.trim());
        BigInteger actual = getChainId();
        if (!expected.equals(actual)) {
            throw new IllegalStateException("Ethereum chainId mismatch: expected=" + expected + " actual=" + actual);
        }
    }

    public BigInteger getErc20BalanceRaw(String tokenContractAddress, String holderAddress) {
        String cleanHolder = Numeric.cleanHexPrefix(requireHex(holderAddress, "holderAddress")).toLowerCase();
        String callData = "0x70a08231" + "000000000000000000000000" + cleanHolder;
        return circuitBreaker.executeWithHedging("ETH", nodeUrl -> {
            JsonNode result = rpc(nodeUrl, "eth_call", List.of(
                Map.of("to", requireHex(tokenContractAddress, "tokenContractAddress"), "data", callData),
                "latest"
            ));
            return quantity(result);
        }, 1_000);
    }

    public String sendRawTransaction(String signedRawTransactionHex) {
        String payload = requireHex(signedRawTransactionHex, "signedRawTransactionHex");
        String expectedTxHash = Numeric.toHexString(org.web3j.crypto.Hash.sha3(Numeric.hexStringToByteArray(payload)));
        return circuitBreaker.executeWithFailover("ETH", nodeUrl -> {
            try {
                return rpc(nodeUrl, "eth_sendRawTransaction", List.of(payload)).asText();
            } catch (IllegalStateException ex) {
                if (ex.getMessage() != null && ex.getMessage().toLowerCase(java.util.Locale.ROOT).contains("already known")) {
                    return expectedTxHash;
                }
                throw ex;
            }
        });
    }

    public long getConfirmations(String txHash) {
        return circuitBreaker.executeWithHedging("ETH", nodeUrl -> {
            JsonNode receipt = rpc(nodeUrl, "eth_getTransactionReceipt", List.of(requireHex(txHash, "txHash")));
            if (receipt.isNull() || receipt.isMissingNode()) {
                JsonNode transaction = rpc(nodeUrl, "eth_getTransactionByHash", List.of(txHash));
                return transaction.isNull() || transaction.isMissingNode() ? -1L : 0L;
            }
            if ("0x0".equalsIgnoreCase(receipt.path("status").asText())) {
                return -1L;
            }
            JsonNode blockNumber = receipt.path("blockNumber");
            if (blockNumber.isMissingNode() || blockNumber.isNull()) {
                return 0L;
            }
            BigInteger latest = quantity(rpc(nodeUrl, "eth_blockNumber", List.of()));
            BigInteger included = quantity(blockNumber);
            return latest.subtract(included).add(BigInteger.ONE).max(BigInteger.ZERO).longValue();
        }, 1_000);
    }

    public BlockchainTransactionObservation observeTransaction(String nodeUrl, String providerId, String txHash, Instant observedAt) throws Exception {
        String hash = requireHex(txHash, "txHash");
        JsonNode receipt = rpc(nodeUrl, "eth_getTransactionReceipt", List.of(hash));
        if (receipt.isNull() || receipt.isMissingNode()) {
            JsonNode transaction = rpc(nodeUrl, "eth_getTransactionByHash", List.of(hash));
            boolean observed = !transaction.isNull() && !transaction.isMissingNode();
            return new BlockchainTransactionObservation(
                "ETH",
                txHash,
                providerId,
                observed,
                false,
                null,
                null,
                observed ? 0L : null,
                observed ? "PENDING" : "NOT_FOUND",
                observedAt
            );
        }
        String status = receipt.path("status").asText();
        boolean success = !"0x0".equalsIgnoreCase(status);
        JsonNode blockNumber = receipt.path("blockNumber");
        Long includedAt = blockNumber.isMissingNode() || blockNumber.isNull() ? null : quantity(blockNumber).longValue();
        Long confirmations = null;
        if (includedAt != null) {
            BigInteger latest = quantity(rpc(nodeUrl, "eth_blockNumber", List.of()));
            confirmations = latest.subtract(BigInteger.valueOf(includedAt)).add(BigInteger.ONE).max(BigInteger.ZERO).longValue();
        }
        java.math.BigDecimal feePaidEth = extractFeePaidEth(receipt);
        return new BlockchainTransactionObservation(
            "ETH",
            txHash,
            providerId,
            true,
            success && includedAt != null,
            includedAt,
            receipt.path("blockHash").isTextual() ? receipt.path("blockHash").asText() : null,
            confirmations,
            success ? "SUCCESS" : "REVERTED",
            observedAt,
            feePaidEth
        );
    }

    private static java.math.BigDecimal extractFeePaidEth(JsonNode receipt) {
        JsonNode gasUsedNode = receipt.path("gasUsed");
        JsonNode priceNode = receipt.path("effectiveGasPrice");
        if (gasUsedNode.isMissingNode() || gasUsedNode.isNull() || priceNode.isMissingNode() || priceNode.isNull()) {
            return null;
        }
        try {
            BigInteger gasUsed = quantity(gasUsedNode);
            BigInteger effPrice = quantity(priceNode);
            return new java.math.BigDecimal(gasUsed.multiply(effPrice)).movePointLeft(18).stripTrailingZeros();
        } catch (Exception ignored) {
            return null;
        }
    }

    public CanonicalBlockReference getCanonicalBlock(long height) {
        return circuitBreaker.executeWithFailover("ETH", nodeUrl -> {
            JsonNode block = rpc(nodeUrl, "eth_getBlockByNumber", List.of(hex(BigInteger.valueOf(height)), false));
            if (block.isMissingNode() || block.isNull()) {
                throw new IllegalStateException("Ethereum block was not found at height " + height);
            }
            return new CanonicalBlockReference(
                "ETH",
                height,
                block.path("hash").asText(),
                block.path("parentHash").isTextual() ? block.path("parentHash").asText() : null
            );
        });
    }

    private JsonNode rpc(String nodeUrl, String method, List<Object> params) throws Exception {
        var request = objectMapper.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", "helium-wallet");
        request.put("method", method);
        request.set("params", objectMapper.valueToTree(params));
        HttpResponse<String> response = httpClient.send(
            HttpRequest.newBuilder(URI.create(nodeUrl))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(request)))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Ethereum RPC " + method + " failed with HTTP " + response.statusCode());
        }
        JsonNode root = objectMapper.readTree(response.body());
        JsonNode error = root.path("error");
        if (!error.isMissingNode() && !error.isNull()) {
            throw new IllegalStateException("Ethereum RPC " + method + " failed: " + error);
        }
        return root.path("result");
    }

    private static BigInteger quantity(JsonNode value) {
        String hex = value.asText();
        if (hex == null || !hex.startsWith("0x")) {
            throw new IllegalStateException("Ethereum RPC returned an invalid quantity");
        }
        return new BigInteger(hex.substring(2), 16);
    }

    private static String hex(BigInteger value) {
        return "0x" + value.toString(16);
    }

    private static String requireHex(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        String hex = value.trim();
        if (!hex.startsWith("0x")) {
            throw new IllegalArgumentException(field + " must be 0x-prefixed hex");
        }
        return hex;
    }

    public record Eip1559BuildData(
        BigInteger chainId,
        BigInteger nonce,
        BigInteger gasLimit,
        BigInteger maxFeePerGas,
        BigInteger maxPriorityFeePerGas
    ) {}
}
