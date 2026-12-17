package com.helium.core.wallet.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Provider-neutral HTTP custody adapter for external HSM/MPC/HD-signer microservices.
 * Exposes GET {healthPath} for health and POST /v1/sign for digest or PSBT signing.
 */
@Component
public class RemoteHttpCustodyProvider implements CustodyProvider {
    private static final Duration HEALTH_CACHE_TTL = Duration.ofSeconds(15);

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String baseUrl;
    private final String bearerToken;
    private final String healthPath;
    private final AtomicReference<HealthCache> healthCache = new AtomicReference<>();

    public RemoteHttpCustodyProvider(
        ObjectMapper objectMapper,
        @Value("${helium.wallet.custody.remote.url:}") String baseUrl,
        @Value("${helium.wallet.custody.remote.token:}") String bearerToken
    ) {
        this(objectMapper, baseUrl, bearerToken, "/health");
    }

    @Autowired
    public RemoteHttpCustodyProvider(
        ObjectMapper objectMapper,
        @Value("${helium.wallet.custody.remote.url:}") String baseUrl,
        @Value("${helium.wallet.custody.remote.token:}") String bearerToken,
        @Value("${helium.wallet.custody.remote.health-path:/health}") String healthPath
    ) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        this.baseUrl = stripTrailingSlashes(baseUrl);
        this.bearerToken = bearerToken == null ? "" : bearerToken.strip();
        this.healthPath = normalizePath(healthPath);
    }

    @Override
    public SigningResult sign(SigningRequest request) {
        if (baseUrl.isBlank() || !isHealthy()) {
            throw new UnsupportedOperationException("Remote HTTP custody signer is not configured or unhealthy");
        }
        Instant start = Instant.now();
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("assetCode", request.assetCode());
            body.put("withdrawalId", request.withdrawalId() == null ? null : request.withdrawalId().toString());
            body.put("keyAlias", request.keyAlias());
            body.put("keyVersion", request.keyVersion());
            body.put("signingAlgorithm", request.signingAlgorithm().name());
            body.put("digestHex", request.digestHex());
            body.put("payloadBase64", request.payloadBase64());
            body.put("unsignedTransaction", request.unsignedTransaction());
            body.put("metadata", request.metadata());

            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/sign"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json");
            if (!bearerToken.isBlank()) {
                builder.header("Authorization", "Bearer " + bearerToken);
            }
            HttpResponse<String> response = httpClient.send(
                builder.POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofString()
            );
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Remote signer failed with HTTP " + response.statusCode() + ": " + response.body());
            }
            JsonNode root = objectMapper.readTree(response.body());
            String signature = root.path("signature").asText("");
            String signedPayload = root.path("signedPayload").asText("");
            if (signature.isBlank() && signedPayload.isBlank()) {
                throw new IllegalStateException("Remote signer returned neither signature nor signedPayload");
            }
            String effectiveSignature = signature.isBlank() ? signedPayload : signature;
            String effectivePayload = signedPayload.isBlank() ? effectiveSignature : signedPayload;
            return new SigningResult(providerName(), effectiveSignature, effectivePayload, Duration.between(start, Instant.now()));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Remote signer interrupted", exception);
        } catch (Exception exception) {
            throw new IllegalStateException("Remote signer failed: " + exception.getMessage(), exception);
        }
    }

    @Override
    public boolean isHealthy() {
        if (baseUrl.isBlank()) {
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
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + healthPath))
                .timeout(Duration.ofSeconds(5))
                .GET();
            if (!bearerToken.isBlank()) {
                builder.header("Authorization", "Bearer " + bearerToken);
            }
            HttpResponse<Void> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.discarding());
            return response.statusCode() >= 200 && response.statusCode() < 300;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception exception) {
            return false;
        }
    }

    @Override
    public String providerName() {
        return "REMOTE_SIGNER";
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

    private static String normalizePath(String path) {
        if (path == null || path.isBlank()) {
            return "/health";
        }
        String clean = path.strip();
        return clean.startsWith("/") ? clean : "/" + clean;
    }

    private record HealthCache(boolean healthy, Instant expiresAt) {}
}
