package com.helium.core.app.api.email;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Resend HTTP API email transport with bounded HTTP timeouts and detailed error reporting.
 */
@Component
public class ResendEmailService implements EmailTransport {

    private static final Logger log = LoggerFactory.getLogger(ResendEmailService.class);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);
    static final String TEST_SENDER = "onboarding@resend.dev";

    private final EmailProperties props;
    private final RestClient restClient;
    private final String apiKey;
    private volatile boolean warnedTestSender;

    @Autowired
    public ResendEmailService(EmailProperties props, RestClient.Builder restClientBuilder) {
        this(
            props,
            restClientBuilder
                .requestFactory(buildRequestFactory())
                .baseUrl(props.resend().baseUrl())
                .build(),
            props.resend().apiKey()
        );
    }

    ResendEmailService(EmailProperties props, RestClient restClient, String apiKey) {
        this.props = props;
        this.restClient = restClient;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
    }

    private static JdkClientHttpRequestFactory buildRequestFactory() {
        HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }

    @Override
    public String providerName() {
        return "resend";
    }

    @Override
    public boolean isConfigured() {
        return !apiKey.isBlank();
    }

    @Override
    public String describeFrom() {
        return sender();
    }

    /**
     * HELIUM_EMAIL_FROM (an address on a domain verified in Resend) with HELIUM_EMAIL_FROM_NAME.
     * Without it, Resend's test sender is used, which only delivers to the Resend account owner's own address.
     */
    String sender() {
        String from = props.fromAddress();
        if (from == null || from.isBlank()) {
            if (!warnedTestSender) {
                warnedTestSender = true;
                log.warn(
                    "HELIUM_EMAIL_FROM is not set: sending from Resend's test sender {}, which only delivers to the Resend account owner. Verify a domain in Resend and set HELIUM_EMAIL_FROM.",
                    TEST_SENDER
                );
            }
            return "Helium <" + TEST_SENDER + ">";
        }
        return props.fromName() + " <" + from.trim() + ">";
    }

    @Override
    public void send(String to, String subject, String htmlBody) {
        if (apiKey.isBlank()) {
            throw new IllegalStateException("Resend API key is missing");
        }

        Map<String, Object> payload = Map.of(
            "from", sender(),
            "to", List.of(to),
            "subject", subject,
            "html", htmlBody
        );

        try {
            restClient.post()
                .uri("/emails")
                .header("Authorization", "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            throw new IllegalStateException(
                "Resend API returned HTTP %d: %s".formatted(ex.getStatusCode().value(), ex.getResponseBodyAsString()),
                ex
            );
        }
    }
}
