package com.helium.core.compliance.application;

import com.helium.core.authuser.application.RegistrationScreeningPort;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Screens new registrations with the sanctions provider when it is configured. Only the display name
 * is known at sign-up, so this is a coarse first pass; the account is held for review on a hit (or
 * when a configured provider cannot be reached, since the provider fails closed).
 */
@Component
public class SanctionsRegistrationScreening implements RegistrationScreeningPort {
    private final SanctionsScreeningProvider provider;

    public SanctionsRegistrationScreening(SanctionsScreeningProvider provider) {
        this.provider = provider;
    }

    @Override
    public boolean requiresReview(UUID userId, String email, String displayName) {
        return provider.isConfigured() && provider.isUserSanctioned(userId, displayName, null);
    }
}
