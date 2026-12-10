package com.helium.core.wallet.infrastructure.blockchain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.wallet.application.BlockchainTransactionObservation;
import com.helium.core.wallet.infrastructure.rpc.CircuitBreakerClient;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Lightweight JSON-RPC client for Solana.
 */
@Component
public class SolanaRpcClient {
    private static final Logger log = LoggerFactory.getLogger(SolanaRpcClient.class);

    private final CircuitBreakerClient circuitBreaker;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public SolanaRpcClient(CircuitBreakerClient circuitBreaker, ObjectMapper objectMapper) {
        this.circuitBreaker = circuitBreaker;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    }

    public String getRecentBlockhash() {
        return circuitBreaker.executeWithHedging("SOL", nodeUrl -> {
            log.debug("Executing getLatestBlockhash on node {}", nodeUrl);
            return rpc(nodeUrl, "getLatestBlockhash", List.of()).path("value").path("blockhash").asText();
        }, 1_000);
    }

    public long getSlot() {
        return circuitBreaker.executeLatestBlockWithHedging("SOL", nodeUrl -> rpc(nodeUrl, "getSlot", List.of()).asLong(), 1_000);
    }

    public String sendTransaction(byte[] signedTx) {
        return sendTransaction(signedTx, false, "processed");
    }

    public String sendTransaction(byte[] signedTx, boolean skipPreflight, String commitment) {
        return circuitBreaker.executeWithFailover("SOL", nodeUrl -> {
            log.debug("Executing sendTransaction on node {}", nodeUrl);
            String encoded = Base64.getEncoder().encodeToString(signedTx);
            return rpc(nodeUrl, "sendTransaction", List.of(encoded, Map.of(
                "encoding", "base64",
                "skipPreflight", skipPreflight,
                "preflightCommitment", requireCommitment(commitment),
                "maxRetries", 3
            ))).asText();
        });
    }

    public long getConfirmations(String signature) {
        return circuitBreaker.executeWithHedging("SOL", nodeUrl -> {
            JsonNode status = rpc(nodeUrl, "getSignatureStatuses", List.of(
                List.of(signature),
                Map.of("searchTransactionHistory", true)
            )).path("value").path(0);
            if (status.isMissingNode() || status.isNull()) {
                return 0L;
            }
            if (!status.path("err").isNull()) {
                return -1L;
            }
            JsonNode confirmations = status.path("confirmations");
            if (confirmations.isNumber()) {
                return confirmations.asLong();
            }
            return "finalized".equals(status.path("confirmationStatus").asText()) ? 32L : 0L;
        }, 1_000);
    }

    public BlockchainTransactionObservation observeTransaction(String nodeUrl, String providerId, String signature, Instant observedAt) throws Exception {
        JsonNode status = rpc(nodeUrl, "getSignatureStatuses", List.of(
            List.of(signature),
            Map.of("searchTransactionHistory", true)
        )).path("value").path(0);
        if (status.isMissingNode() || status.isNull()) {
            return new BlockchainTransactionObservation("SOL", signature, providerId, false, false, null, null, null, "NOT_FOUND", observedAt);
        }
        boolean failed = !status.path("err").isNull();
        Long confirmations = null;
        if (status.path("confirmations").isNumber()) {
            confirmations = status.path("confirmations").asLong();
        } else if ("finalized".equals(status.path("confirmationStatus").asText())) {
            confirmations = 32L;
        } else {
            confirmations = 0L;
        }
        BigDecimal feePaidSol = null;
        String blockhash = null;
        try {
            JsonNode tx = rpc(nodeUrl, "getTransaction", List.<Object>of(signature, Map.of(
                "encoding", "json",
                "maxSupportedTransactionVersion", 0
            )));
            if (!tx.isMissingNode() && !tx.isNull()) {
                JsonNode bh = tx.path("transaction").path("message").path("recentBlockhash");
                blockhash = bh.isTextual() ? bh.asText() : null;
                if (tx.path("meta").path("fee").canConvertToLong()) {
                    feePaidSol = BigDecimal.valueOf(tx.path("meta").path("fee").asLong()).movePointLeft(9).stripTrailingZeros();
                }
            }
        } catch (Exception ignored) {
            // fallback without fee
        }
        return new BlockchainTransactionObservation(
            "SOL",
            signature,
            providerId,
            true,
            !failed && status.path("slot").isNumber(),
            status.path("slot").isNumber() ? status.path("slot").asLong() : null,
            blockhash,
            confirmations,
            failed ? "FAILED" : status.path("confirmationStatus").asText("processed").toUpperCase(),
            observedAt,
            feePaidSol
        );
    }

    public List<DetectedDeposit> scanSlotRange(long startSlot, long endSlot, Map<String, String> watchedAddresses) {
        return scanSlotRange(startSlot, endSlot, watchedAddresses, List.of());
    }

    public List<DetectedDeposit> scanSlotRange(
        long startSlot,
        long endSlot,
        Map<String, String> watchedAddresses,
        List<com.helium.core.wallet.domain.BlockchainNetwork> splTokenNetworks
    ) {
        if (endSlot < startSlot || watchedAddresses.isEmpty()) {
            return List.of();
        }
        Map<String, com.helium.core.wallet.domain.BlockchainNetwork> mintToNetwork = new java.util.HashMap<>();
        if (splTokenNetworks != null) {
            for (var tokenNetwork : splTokenNetworks) {
                if (tokenNetwork.isToken() && tokenNetwork.depositEnabled()) {
                    mintToNetwork.put(tokenNetwork.tokenContractAddress().trim(), tokenNetwork);
                }
            }
        }
        return circuitBreaker.executeWithFailover("SOL", nodeUrl -> {
            List<DetectedDeposit> deposits = new ArrayList<>();
            JsonNode validSlots = rpc(nodeUrl, "getBlocks", List.<Object>of(startSlot, endSlot, Map.of("commitment", "finalized")));
            if (!validSlots.isArray() || validSlots.isEmpty()) {
                return deposits;
            }
            for (JsonNode slotNode : validSlots) {
                long slot = slotNode.asLong();
                JsonNode block = rpc(nodeUrl, "getBlock", List.<Object>of(slot, Map.of(
                    "encoding", "jsonParsed",
                    "transactionDetails", "full",
                    "rewards", false,
                    "commitment", "finalized",
                    "maxSupportedTransactionVersion", 0
                )));
                if (block.isMissingNode() || block.isNull()) {
                    continue;
                }
                for (JsonNode txEntry : block.path("transactions")) {
                    JsonNode meta = txEntry.path("meta");
                    if (!meta.path("err").isNull()) {
                        continue;
                    }
                    String signature = txEntry.path("transaction").path("signatures").path(0).asText("");
                    if (signature.isBlank()) {
                        continue;
                    }
                    extractNativeSolDepositsFromTx(txEntry, signature, watchedAddresses, deposits);
                    if (!mintToNetwork.isEmpty()) {
                        extractSplDepositsFromTx(meta, signature, watchedAddresses, mintToNetwork, deposits);
                    }
                }
            }
            return deposits;
        });
    }

    public String getGenesisHash() {
        return circuitBreaker.executeWithHedging("SOL", nodeUrl -> rpc(nodeUrl, "getGenesisHash", List.of()).asText(), 1_000);
    }

    public void verifyChainIdentity(String expectedGenesisHash) {
        if (expectedGenesisHash == null || expectedGenesisHash.isBlank()) {
            return;
        }
        String actual = getGenesisHash();
        if (!expectedGenesisHash.trim().equals(actual)) {
            throw new IllegalStateException("Solana genesisHash mismatch: expected=" + expectedGenesisHash + " actual=" + actual);
        }
    }

    public CanonicalBlockReference getCanonicalBlock(long slot) {
        return circuitBreaker.executeWithFailover("SOL", nodeUrl -> {
            JsonNode block = rpc(nodeUrl, "getBlock", List.<Object>of(slot, Map.of(
                "encoding", "json",
                "transactionDetails", "none",
                "rewards", false,
                "maxSupportedTransactionVersion", 0
            )));
            if (block.isMissingNode() || block.isNull()) {
                throw new IllegalStateException("Solana block was not found at slot " + slot);
            }
            return new CanonicalBlockReference(
                "SOL",
                slot,
                block.path("blockhash").asText(),
                block.path("previousBlockhash").isTextual() ? block.path("previousBlockhash").asText() : null
            );
        });
    }

    public BigDecimal estimatePriorityFeeLamports() {
        return estimatePriorityFeeLamports(List.of(), 50);
    }

    public BigDecimal estimatePriorityFeeLamports(List<String> lockAccounts, int percentile) {
        return circuitBreaker.executeWithHedging("SOL", nodeUrl -> {
            List<Object> params = lockAccounts == null || lockAccounts.isEmpty() ? List.of() : List.of(lockAccounts);
            JsonNode fees = rpc(nodeUrl, "getRecentPrioritizationFees", params);
            if (!fees.isArray() || fees.isEmpty()) {
                return BigDecimal.ZERO;
            }
            List<Long> values = new ArrayList<>();
            for (JsonNode fee : fees) {
                values.add(fee.path("prioritizationFee").asLong(0L));
            }
            values.sort(Long::compareTo);
            int clamped = Math.max(0, Math.min(100, percentile));
            int idx = (int) Math.min(values.size() - 1, Math.round((clamped / 100.0) * (values.size() - 1)));
            return BigDecimal.valueOf(values.get(idx));
        }, 1_000);
    }

    public long getMinimumBalanceForRentExemption(int accountDataSize) {
        return circuitBreaker.executeWithHedging("SOL", nodeUrl ->
            rpc(nodeUrl, "getMinimumBalanceForRentExemption", List.<Object>of(accountDataSize)).asLong(890_880L), 1_000);
    }

    public BigInteger getSplTokenBalanceRaw(String ownerAddress, String mintAddress) {
        return circuitBreaker.executeWithHedging("SOL", nodeUrl -> {
            JsonNode value = rpc(nodeUrl, "getTokenAccountsByOwner", List.<Object>of(
                ownerAddress,
                Map.of("mint", mintAddress),
                Map.of("encoding", "jsonParsed")
            )).path("value");
            if (!value.isArray()) {
                return BigInteger.ZERO;
            }
            BigInteger sum = BigInteger.ZERO;
            for (JsonNode account : value) {
                String amountStr = account.path("account").path("data").path("parsed")
                    .path("info").path("tokenAmount").path("amount").asText("0");
                sum = sum.add(new BigInteger(amountStr));
            }
            return sum;
        }, 1_000);
    }

    public String getDurableNonceValue(String nonceAccountAddress) {
        return circuitBreaker.executeWithHedging("SOL", nodeUrl -> {
            JsonNode info = rpc(nodeUrl, "getAccountInfo", List.<Object>of(
                nonceAccountAddress,
                Map.of("encoding", "jsonParsed", "commitment", "finalized")
            )).path("value").path("data").path("parsed").path("info").path("blockhash");
            return info.isTextual() ? info.asText() : null;
        }, 1_000);
    }

    /** Returns the validator-calculated fee for an unsigned, compiled transaction message. */
    public BigDecimal getFeeForMessage(byte[] compiledMessage) {
        return circuitBreaker.executeWithHedging("SOL", nodeUrl -> {
            String encodedMessage = Base64.getEncoder().encodeToString(compiledMessage);
            JsonNode value = rpc(nodeUrl, "getFeeForMessage", List.<Object>of(encodedMessage, Map.of(
                "commitment", "processed"
            ))).path("value");
            if (value.isNull() || !value.canConvertToLong()) {
                throw new IllegalStateException("Solana RPC getFeeForMessage returned no fee");
            }
            return BigDecimal.valueOf(value.asLong()).movePointLeft(9);
        }, 1_000);
    }

    public BigDecimal getBalance(String address) {
        return circuitBreaker.executeWithHedging("SOL", nodeUrl -> {
            JsonNode value = rpc(nodeUrl, "getBalance", List.<Object>of(address, Map.of(
                "commitment", "processed"
            ))).path("value");
            if (!value.canConvertToLong()) {
                throw new IllegalStateException("Solana RPC getBalance returned an invalid balance");
            }
            return BigDecimal.valueOf(value.asLong()).movePointLeft(9);
        }, 1_000);
    }

    private static void extractNativeSolDepositsFromTx(
        JsonNode txEntry,
        String signature,
        Map<String, String> watchedAddresses,
        List<DetectedDeposit> deposits
    ) {
        JsonNode keys = txEntry.path("transaction").path("message").path("accountKeys");
        JsonNode preBalances = txEntry.path("meta").path("preBalances");
        JsonNode postBalances = txEntry.path("meta").path("postBalances");
        for (int i = 0; i < keys.size() && i < preBalances.size() && i < postBalances.size(); i++) {
            String pubkey = keys.path(i).isTextual()
                ? keys.path(i).asText()
                : keys.path(i).path("pubkey").asText();
            String watched = watchedAddresses.get(pubkey);
            if (watched == null) {
                continue;
            }
            long delta = postBalances.path(i).asLong() - preBalances.path(i).asLong();
            if (delta <= 0) {
                continue;
            }
            BigDecimal amount = BigDecimal.valueOf(delta).movePointLeft(9).stripTrailingZeros();
            deposits.add(new DetectedDeposit("SOL", signature, i, amount, "SOL", watched));
        }
    }

    private static void extractSplDepositsFromTx(
        JsonNode meta,
        String signature,
        Map<String, String> watchedAddresses,
        Map<String, com.helium.core.wallet.domain.BlockchainNetwork> mintToNetwork,
        List<DetectedDeposit> deposits
    ) {
        Map<String, BigDecimal> preAmounts = new java.util.HashMap<>();
        for (JsonNode pre : meta.path("preTokenBalances")) {
            String mint = pre.path("mint").asText("");
            String owner = pre.path("owner").asText("");
            if (!mintToNetwork.containsKey(mint) || !watchedAddresses.containsKey(owner)) {
                continue;
            }
            String key = pre.path("accountIndex").asInt(-1) + "|" + mint + "|" + owner;
            preAmounts.put(key, parseTokenUiAmount(pre));
        }
        for (JsonNode post : meta.path("postTokenBalances")) {
            String mint = post.path("mint").asText("");
            String owner = post.path("owner").asText("");
            var network = mintToNetwork.get(mint);
            String watched = watchedAddresses.get(owner);
            if (network == null || watched == null) {
                continue;
            }
            int accountIndex = post.path("accountIndex").asInt(0);
            String key = accountIndex + "|" + mint + "|" + owner;
            BigDecimal preAmount = preAmounts.getOrDefault(key, BigDecimal.ZERO);
            BigDecimal postAmount = parseTokenUiAmount(post);
            BigDecimal delta = postAmount.subtract(preAmount).stripTrailingZeros();
            if (delta.signum() > 0) {
                deposits.add(new DetectedDeposit(
                    network.networkCode(),
                    signature,
                    10_000 + accountIndex,
                    delta,
                    network.assetCode(),
                    watched
                ));
            }
        }
    }

    private static BigDecimal parseTokenUiAmount(JsonNode tokenBalance) {
        JsonNode ui = tokenBalance.path("uiTokenAmount");
        if (ui.path("amount").isTextual() && ui.path("decimals").isNumber()) {
            try {
                BigInteger raw = new BigInteger(ui.path("amount").asText());
                return new BigDecimal(raw).movePointLeft(ui.path("decimals").asInt());
            } catch (NumberFormatException ignored) {
                // Fallback below
            }
        }
        String uiStr = ui.path("uiAmountString").asText("");
        return uiStr.isBlank() ? BigDecimal.ZERO : new BigDecimal(uiStr);
    }

    private String solanaRecentBlockhash(String nodeUrl, String signature) throws Exception {
        JsonNode transaction = rpc(nodeUrl, "getTransaction", List.<Object>of(signature, Map.of(
            "encoding", "json",
            "maxSupportedTransactionVersion", 0
        )));
        JsonNode blockhash = transaction.path("transaction").path("message").path("recentBlockhash");
        return blockhash.isTextual() ? blockhash.asText() : null;
    }

    private JsonNode rpc(String nodeUrl, String method, List<Object> params) throws Exception {
        var body = objectMapper.createObjectNode();
        body.put("jsonrpc", "2.0");
        body.put("id", "helium-wallet");
        body.put("method", method);
        body.set("params", objectMapper.valueToTree(params));
        HttpResponse<String> response = httpClient.send(
            HttpRequest.newBuilder(URI.create(nodeUrl))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Solana RPC " + method + " failed with HTTP " + response.statusCode());
        }
        JsonNode root = objectMapper.readTree(response.body());
        JsonNode error = root.path("error");
        if (!error.isMissingNode() && !error.isNull()) {
            throw new IllegalStateException("Solana RPC " + method + " failed: " + error);
        }
        return root.path("result");
    }

    private static String requireCommitment(String commitment) {
        if (commitment == null || commitment.isBlank()) {
            return "processed";
        }
        return switch (commitment.trim()) {
            case "processed", "confirmed", "finalized" -> commitment.trim();
            default -> throw new IllegalArgumentException("unsupported Solana commitment");
        };
    }
}
