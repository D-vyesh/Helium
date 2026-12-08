package com.helium.core.app.api.email;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "helium.email")
public record EmailProperties(
    String fromAddress,
    String fromName,
    String baseUrl,
    boolean enabled
) {
    public EmailProperties {
        // A blank fromAddress is kept: ResendEmailService then falls back to Resend's test sender.
        if (fromName == null || fromName.isBlank()) {
            fromName = "HELIUM Exchange";
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "http://localhost:3000";
        }
    }
}
