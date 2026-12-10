package com.helium.core.wallet.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class OfflineCustodyProvider implements CustodyProvider {
    private final Path responseDirectory;
    private final ObjectMapper objectMapper;

    public OfflineCustodyProvider(@Value("${helium.wallet.custody.offline.response-directory:}") String responseDirectory) {
        this(responseDirectory, new ObjectMapper());
    }

    @Autowired
    public OfflineCustodyProvider(
        @Value("${helium.wallet.custody.offline.response-directory:}") String responseDirectory,
        ObjectMapper objectMapper
    ) {
        this.responseDirectory = responseDirectory == null || responseDirectory.isBlank()
            ? null
            : Path.of(responseDirectory);
        this.objectMapper = objectMapper;
    }

    @Override
    public SigningResult sign(SigningRequest request) {
        if (!isHealthy()) {
            throw new UnsupportedOperationException("Offline custody response directory is not configured");
        }
        Instant start = Instant.now();
        Path responseFile = responseDirectory.resolve(request.withdrawalId() + ".signature");
        Path requestFile = responseDirectory.resolve(request.withdrawalId() + ".request.json");
        try {
            if (!Files.isRegularFile(responseFile)) {
                exportPendingRequestIfAbsent(requestFile, request);
                throw new OfflineSignaturePendingException(
                    "awaiting operator offline signature for withdrawal " + request.withdrawalId()
                );
            }
            String signature = Files.readString(responseFile, StandardCharsets.UTF_8).trim();
            if (signature.isBlank()) {
                throw new IllegalStateException("offline signature response is empty");
            }
            archiveProcessedArtifacts(request.withdrawalId(), requestFile, responseFile);
            return new SigningResult(providerName(), signature, signature, Duration.between(start, Instant.now()));
        } catch (OfflineSignaturePendingException pending) {
            throw pending;
        } catch (Exception exception) {
            throw new IllegalStateException("Offline custody signing failed: " + exception.getMessage(), exception);
        }
    }

    private void exportPendingRequestIfAbsent(Path requestFile, SigningRequest request) throws Exception {
        if (Files.exists(requestFile)) {
            return;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("withdrawalId", request.withdrawalId().toString());
        payload.put("assetCode", request.assetCode());
        payload.put("keyAlias", request.keyAlias());
        payload.put("keyVersion", request.keyVersion());
        payload.put("signingAlgorithm", request.signingAlgorithm().name());
        payload.put("digestHex", request.digestHex());
        payload.put("payloadBase64", request.payloadBase64());
        payload.put("unsignedTransaction", request.unsignedTransaction());
        payload.put("metadata", request.metadata());
        Path tmp = responseDirectory.resolve(request.withdrawalId() + ".request.json.tmp");
        Files.writeString(tmp, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(payload), StandardCharsets.UTF_8);
        Files.move(tmp, requestFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private void archiveProcessedArtifacts(java.util.UUID withdrawalId, Path requestFile, Path responseFile) {
        try {
            Path processedDir = responseDirectory.resolve("processed");
            Files.createDirectories(processedDir);
            if (Files.isRegularFile(responseFile)) {
                Files.move(responseFile, processedDir.resolve(withdrawalId + ".signature"), StandardCopyOption.REPLACE_EXISTING);
            }
            if (Files.isRegularFile(requestFile)) {
                Files.move(requestFile, processedDir.resolve(withdrawalId + ".request.json"), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception ignored) {
            // Non-fatal archive cleanup; signature was already read
        }
    }

    @Override
    public boolean isHealthy() {
        return responseDirectory != null && Files.isDirectory(responseDirectory);
    }

    @Override
    public String providerName() {
        return "OFFLINE";
    }
}
