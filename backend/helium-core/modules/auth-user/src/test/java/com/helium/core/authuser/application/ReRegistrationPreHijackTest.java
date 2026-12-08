package com.helium.core.authuser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.helium.core.authuser.domain.Credential;
import com.helium.core.authuser.domain.EmailVerificationToken;
import com.helium.core.authuser.domain.UserAccount;
import com.helium.core.authuser.domain.UserAccountStatus;
import com.helium.core.authuser.infrastructure.CredentialRepository;
import com.helium.core.authuser.infrastructure.EmailVerificationTokenRepository;
import com.helium.core.authuser.infrastructure.RoleGrantRepository;
import com.helium.core.authuser.infrastructure.UserAccountRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Re-registering an unverified address must not replace the password straight away: whoever knows the
 * address could otherwise set a password on an account whose owner later verifies it.
 */
class ReRegistrationPreHijackTest {
    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");
    private static final String OWNER_HASH = "$argon2id$v=19$owner";
    private static final String ATTACKER_HASH = "$argon2id$v=19$attacker";

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final List<EmailVerificationToken> tokens = new ArrayList<>();
    private UserAccount account;
    private Credential credential;
    private CredentialRepository credentialRepository;
    private TokenCodec tokenCodec;
    private RegistrationTransactionService registration;
    private EmailVerificationService verification;

    @BeforeEach
    void setUp() {
        account = UserAccount.register("owner@example.com", "Owner", NOW);
        credential = Credential.create(account.id(), OWNER_HASH, NOW);

        UserAccountRepository accounts = mock(UserAccountRepository.class);
        when(accounts.findByEmailForUpdate("owner@example.com")).thenReturn(Optional.of(account));
        when(accounts.findByIdForUpdate(account.id())).thenReturn(Optional.of(account));

        credentialRepository = mock(CredentialRepository.class);
        when(credentialRepository.findByUserId(account.id())).thenReturn(Optional.of(credential));

        EmailVerificationTokenRepository tokenRepository = mock(EmailVerificationTokenRepository.class);
        when(tokenRepository.save(any(EmailVerificationToken.class))).thenAnswer(invocation -> {
            tokens.add(invocation.getArgument(0));
            return invocation.getArgument(0);
        });
        when(tokenRepository.findAllByUserIdAndConsumedAtIsNull(account.id()))
            .thenAnswer(invocation -> tokens.stream().filter(token -> !token.isConsumed()).toList());
        when(tokenRepository.findByTokenHash(any())).thenAnswer(invocation -> tokens.stream()
            .filter(token -> hashOf(token).equals(invocation.getArgument(0)))
            .findFirst());

        tokenCodec = mock(TokenCodec.class);
        when(tokenCodec.hash(any())).thenAnswer(invocation -> invocation.<String>getArgument(0));

        SecurityAuditService audit = mock(SecurityAuditService.class);
        registration = new RegistrationTransactionService(
            accounts, credentialRepository, mock(RoleGrantRepository.class), tokenRepository, audit, clock
        );
        verification = new EmailVerificationService(
            accounts, tokenRepository, credentialRepository, tokenCodec, audit, mock(EmailService.class), clock
        );

        // The owner's original sign-up token (issued with the account, no pending password).
        tokens.add(EmailVerificationToken.issue(account.id(), "1".repeat(64), Duration.ofHours(24), NOW));
    }

    @Test
    void reRegistrationLeavesThePasswordAndEarlierLinksUntouched() {
        registration.register("owner@example.com", "Mallory", ATTACKER_HASH, "2".repeat(64), SecurityContextData.system());

        assertThat(credential.passwordHash()).isEqualTo(OWNER_HASH);
        verify(credentialRepository, never()).save(any());
        assertThat(tokens).hasSize(2);
        assertThat(tokens.get(0).isConsumed()).as("owner's own link still works").isFalse();
        assertThat(tokens.get(1).pendingPasswordHash()).contains(ATTACKER_HASH);
    }

    @Test
    void ownersOwnLinkVerifiesWithTheOwnersPasswordAndKillsTheOtherLink() {
        registration.register("owner@example.com", "Mallory", ATTACKER_HASH, "2".repeat(64), SecurityContextData.system());

        verification.verify("1".repeat(64), SecurityContextData.system());

        assertThat(account.status()).isEqualTo(UserAccountStatus.ACTIVE);
        assertThat(credential.passwordHash()).isEqualTo(OWNER_HASH);
        assertThat(tokens.get(1).isConsumed()).as("re-registration link is invalidated").isTrue();
    }

    @Test
    void reRegistrationLinkAppliesItsPendingPasswordWhenConsumed() {
        // A genuine owner who forgot the first password registers again and uses the newest link.
        registration.register("owner@example.com", "Owner", ATTACKER_HASH, "2".repeat(64), SecurityContextData.system());

        verification.verify("2".repeat(64), SecurityContextData.system());

        assertThat(credential.passwordHash()).isEqualTo(ATTACKER_HASH);
        assertThat(tokens.get(0).isConsumed()).isTrue();
    }

    private static String hashOf(EmailVerificationToken token) {
        try {
            var field = EmailVerificationToken.class.getDeclaredField("tokenHash");
            field.setAccessible(true);
            return (String) field.get(token);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
