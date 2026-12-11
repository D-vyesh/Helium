package com.helium.core.app.api.email;

import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "helium.email")
public record EmailProperties(
    String fromAddress,
    String fromName,
    String baseUrl,
    boolean enabled,
    String provider,
    Resend resend,
    Boolean includeExternalLinks
) {
    public record Resend(String apiKey, String baseUrl) {
        @ConstructorBinding
        public Resend {
            apiKey = apiKey == null ? "" : apiKey.trim();
            if (baseUrl == null || baseUrl.isBlank()) {
                baseUrl = "https://api.resend.com";
            } else {
                baseUrl = baseUrl.trim().replaceAll("/+$", "");
            }
        }
    }

    /** Convenience 4-arg constructor preserving existing test call sites. */
    public EmailProperties(String fromAddress, String fromName, String baseUrl, boolean enabled) {
        this(fromAddress, fromName, baseUrl, enabled, "auto", new Resend("", "https://api.resend.com"), Boolean.TRUE);
    }

    /** Convenience 6-arg constructor preserving existing test call sites. */
    public EmailProperties(
        String fromAddress,
        String fromName,
        String baseUrl,
        boolean enabled,
        String provider,
        Resend resend
    ) {
        this(fromAddress, fromName, baseUrl, enabled, provider, resend, Boolean.TRUE);
    }

    @ConstructorBinding
    public EmailProperties {
        if (fromName == null || fromName.isBlank()) {
            fromName = "Helium";
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "http://localhost:3000";
        } else {
            baseUrl = baseUrl.trim().replaceAll("/+$", "");
            if (baseUrl.isBlank()) {
                baseUrl = "http://localhost:3000";
            }
        }
        provider = (provider == null || provider.isBlank())
            ? "auto"
            : provider.trim().toLowerCase(Locale.ROOT);
        if (resend == null) {
            resend = new Resend("", "https://api.resend.com");
        }
        if (includeExternalLinks == null) {
            includeExternalLinks = Boolean.TRUE;
        }
    }

    public boolean linksEnabled() {
        return !Boolean.FALSE.equals(includeExternalLinks);
    }
}
