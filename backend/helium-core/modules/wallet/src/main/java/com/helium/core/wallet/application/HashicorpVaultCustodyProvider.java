package com.helium.core.wallet.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.wallet.domain.SigningAlgorithm;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class HashicorpVaultCustodyProvider implements CustodyProvider {
    private static final Duration HEALTH_CACHE_TTL = Duration.ofSeconds(15);

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String address;
    private final String token;
    private final String namespace;
    private final AtomicReference<HealthCache> healthCache = new AtomicReference<>();

    public HashicorpVaultCustodyProvider(
        ObjectMapper objectMapper,
        @Value("${helium.wallet.custody.vault.address:}") String address,
        @Value("${helium.wallet.custody.vault.token:}") String token
    ) {
        this(objectMapper, address, token, "");
    }

    @Autowired
    public HashicorpVaultCustodyProvider(
        ObjectMapper objectMapper,
        @Value("${helium.wallet.custody.vault.address:}") String address,
        @Value("${helium.wallet.custody.vault.token:}") String token,
        @Value("${helium.wallet.custody.vault.namespace:}") String namespace
    ) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        this.address = stripTrailingSlashes(address);
        this.token = token == null ? "" : token.strip();
        this.namespace = namespace == null ? "" : namespace.strip();
    }

    @Override
    public SigningResult sign(SigningRequest request) {
        if (address.isBlank() || token.isBlank() || !isHealthy()) {
            throw new UnsupportedOperationException("Hashicorp Vault custody signing is not configured or unhealthy");
        }
        Instant start = Instant.now();
        try {
            List<String> multiInputDigests = extractMultiInputDigests(request.metadata());
            if (!multiInputDigests.isEmpty() && request.signingAlgorithm() == SigningAlgorithm.SECP256K1_ECDSA) {
                List<String> sigs = new ArrayList<>();
                for (String digestHex : multiInputDigests) {
                    String b64 = Base64.getEncoder().encodeToString(CryptoEncoding.decodeHex(digestHex, "inputDigest"));
                    sigs.add(signSingle(request, b64));
                }
                String jsonArray = objectMapper.writeValueAsString(sigs);
                return new SigningResult(providerName(), jsonArray, jsonArray, Duration.between(start, Instant.now()));
            }
            String signature = signSingle(request, request.payloadBase64());
            return new SigningResult(providerName(), signature, signature, Duration.between(start, Instant.now()));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Vault signing interrupted", exception);
        } catch (Exception exception) {
            throw new IllegalStateException("Vault signing failed: " + exception.getMessage(), exception);
        }
    }

    private String signSingle(SigningRequest request, String payloadBase64) throws Exception {
        Map<String, Object> bodyMap = new LinkedHashMap<>();
        bodyMap.put("input", payloadBase64);
        boolean isEcdsa = request.signingAlgorithm() == SigningAlgorithm.SECP256K1_ECDSA;
        bodyMap.put("prehashed", isEcdsa);
        if (isEcdsa) {
            bodyMap.put("marshaling_algorithm", "asn1");
        }
        if (request.keyVersion() != null && !request.keyVersion().isBlank()) {
            String numeric = request.keyVersion().trim().replaceFirst("^v", "");
            if (numeric.matches("\\d+")) {
                bodyMap.put("key_version", Integer.parseInt(numeric));
            }
        }
        String encodedAlias = URLEncoder.encode(request.keyAlias(), StandardCharsets.UTF_8);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(address + "/v1/transit/sign/" + encodedAlias))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json")
            .header("X-Vault-Token", token);
        if (!namespace.isBlank()) {
            builder.header("X-Vault-Namespace", namespace);
        }
        HttpResponse<String> response = httpClient.send(
            builder.POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(bodyMap))).build(),
            HttpResponse.BodyHandlers.ofString()
        );
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Vault signing failed with HTTP " + response.statusCode() + ": " + response.body());
        }
        JsonNode root = objectMapper.readTree(response.body());
        String signature = root.path("data").path("signature").asText();
        if (signature == null || signature.isBlank()) {
            throw new IllegalStateException("Vault signing response did not contain a signature");
        }
        return signature;
    }

    private List<String> extractMultiInputDigests(String metadata) {
        if (metadata == null || !metadata.contains("inputDigestsHex")) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(metadata);
            JsonNode arr = node.path("inputDigestsHex");
            if (arr.isArray()) {
                List<String> digests = new ArrayList<>();
                arr.forEach(item -> digests.add(item.asText()));
                return digests;
            }
        } catch (Exception ignored) {
            // ignore
        }
        return List.of();
    }

    @Override
    public boolean isHealthy() {
        if (address.isBlank() || token.isBlank()) {
            return false;
        }
        HealthCache cached = healthCache.get();
        Instant now = Instant.now();
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return cached.healthy();
        }
        boolean healthy = probeHealth();
        healthCache.set(new HealthCache(healthy, now.plus(HEALTH_CACHE_TTL)));
        return healthy;
    }

    private boolean probeHealth() {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(
                    URI.create(address + "/v1/sys/health?standbyok=true&perfstandbyok=true")
                )
                .timeout(Duration.ofSeconds(5))
                .GET();
            if (!namespace.isBlank()) {
                builder.header("X-Vault-Namespace", namespace);
            }
            HttpResponse<Void> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.discarding());
            int status = response.statusCode();
            return status == 200 || status == 429 || status == 472 || status == 473;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception exception) {
            return false;
        }
    }

    @Override
    public String providerName() {
        return "HASHICORP_VAULT";
    }

    private static String stripTrailingSlashes(String value) {
        if (value == null) {
            return "";
        }
        String clean = value.strip();
        while (clean.endsWith("/")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        return clean;
    }

    private record HealthCache(boolean healthy, Instant expiresAt) {}
}
