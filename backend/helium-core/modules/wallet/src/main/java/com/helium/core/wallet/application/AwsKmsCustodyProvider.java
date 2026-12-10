package com.helium.core.wallet.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.wallet.domain.SigningAlgorithm;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.kms.KmsClient;
import software.amazon.awssdk.services.kms.KmsClientBuilder;
import software.amazon.awssdk.services.kms.model.DescribeKeyRequest;
import software.amazon.awssdk.services.kms.model.KeyState;
import software.amazon.awssdk.services.kms.model.MessageType;
import software.amazon.awssdk.services.kms.model.SignRequest;
import software.amazon.awssdk.services.kms.model.SignResponse;
import software.amazon.awssdk.services.kms.model.SigningAlgorithmSpec;

@Component
public class AwsKmsCustodyProvider implements CustodyProvider {
    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final String region;
    private final String endpointOverride;
    private volatile KmsClient kmsClient;

    public AwsKmsCustodyProvider() {
        this(new ObjectMapper(), false, "us-east-1", "");
    }

    @Autowired
    public AwsKmsCustodyProvider(
        ObjectMapper objectMapper,
        @Value("${helium.wallet.custody.aws-kms.enabled:false}") boolean enabled,
        @Value("${helium.wallet.custody.aws-kms.region:us-east-1}") String region,
        @Value("${helium.wallet.custody.aws-kms.endpoint:}") String endpointOverride
    ) {
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.region = region == null || region.isBlank() ? "us-east-1" : region.trim();
        this.endpointOverride = endpointOverride == null ? "" : endpointOverride.trim();
    }

    @PreDestroy
    public void close() {
        KmsClient client = this.kmsClient;
        if (client != null) {
            client.close();
        }
    }

    @Override
    public SigningResult sign(SigningRequest request) {
        if (!enabled) {
            throw new UnsupportedOperationException("AWS KMS custody signing is disabled (helium.wallet.custody.aws-kms.enabled=false)");
        }
        if (request.signingAlgorithm() != SigningAlgorithm.SECP256K1_ECDSA) {
            throw new UnsupportedOperationException("AWS KMS does not natively sign " + request.signingAlgorithm());
        }
        Instant start = Instant.now();
        KmsClient client = client();
        List<String> multiInputDigests = extractMultiInputDigests(request.metadata());
        try {
            if (!multiInputDigests.isEmpty()) {
                List<String> signatures = new ArrayList<>();
                for (String digestHex : multiInputDigests) {
                    byte[] digest = CryptoEncoding.decodeHex(digestHex, "inputDigest");
                    signatures.add(signDigest(client, request.keyAlias(), digest));
                }
                String jsonArray = objectMapper.writeValueAsString(signatures);
                return new SigningResult(providerName(), jsonArray, jsonArray, Duration.between(start, Instant.now()));
            }
            byte[] digest = Base64.getDecoder().decode(request.payloadBase64());
            String derBase64 = signDigest(client, request.keyAlias(), digest);
            return new SigningResult(providerName(), derBase64, derBase64, Duration.between(start, Instant.now()));
        } catch (Exception exception) {
            throw new IllegalStateException("AWS KMS signing failed: " + exception.getMessage(), exception);
        }
    }

    public boolean isKeyEnabled(String keyIdOrAlias) {
        if (!isHealthy()) {
            return false;
        }
        var response = client().describeKey(DescribeKeyRequest.builder().keyId(keyIdOrAlias).build());
        return response.keyMetadata().enabled() && response.keyMetadata().keyState() == KeyState.ENABLED;
    }

    private String signDigest(KmsClient client, String keyId, byte[] digest32) {
        SignResponse response = client.sign(SignRequest.builder()
            .keyId(keyId)
            .message(SdkBytes.fromByteArray(digest32))
            .messageType(MessageType.DIGEST)
            .signingAlgorithm(SigningAlgorithmSpec.ECDSA_SHA_256)
            .build());
        return Base64.getEncoder().encodeToString(response.signature().asByteArray());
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

    private KmsClient client() {
        KmsClient current = this.kmsClient;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (this.kmsClient == null) {
                KmsClientBuilder builder = KmsClient.builder().region(Region.of(region));
                if (!endpointOverride.isBlank()) {
                    builder.endpointOverride(URI.create(endpointOverride));
                }
                this.kmsClient = builder.build();
            }
            return this.kmsClient;
        }
    }

    @Override
    public boolean isHealthy() {
        return enabled;
    }

    @Override
    public String providerName() {
        return "AWS_KMS";
    }
}
