package com.helium.core.authuser.application;

import java.util.UUID;

/**
 * Screens a newly registered account (for example against sanctions lists). Implemented outside the
 * auth module; when no implementation is present registrations are not screened.
 */
public interface RegistrationScreeningPort {
    /** True when the account must be held (suspended) for compliance review before it can be used. */
    boolean requiresReview(UUID userId, String email, String displayName);
}
