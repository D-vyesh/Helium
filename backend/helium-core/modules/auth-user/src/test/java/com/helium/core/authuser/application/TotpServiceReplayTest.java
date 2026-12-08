package com.helium.core.authuser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.helium.core.authuser.domain.AuthValidationException;
import com.helium.core.authuser.domain.MfaMethod;
import com.helium.core.authuser.domain.MfaSession;
import com.helium.core.authuser.domain.MfaStatus;
import com.helium.core.authuser.domain.MfaType;
import com.helium.core.authuser.domain.TotpSecret;
import com.helium.core.authuser.domain.UserAccount;
import com.helium.core.authuser.infrastructure.MfaMethodRepository;
import com.helium.core.authuser.infrastructure.MfaSessionRepository;
import com.helium.core.authuser.infrastructure.RoleGrantRepository;
import com.helium.core.authuser.infrastructure.TotpBackupCodeRepository;
import com.helium.core.authuser.infrastructure.TotpSecretRepository;
import com.helium.core.authuser.infrastructure.UserAccountRepository;
import com.helium.core.authuser.infrastructure.UserSessionRepository;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A TOTP code may be used once: a replay of it, or of any older code, is refused. */
class TotpServiceReplayTest {
    private static final SecurityContextData CONTEXT = SecurityContextData.system();

    private final UUID userId = UUID.randomUUID();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-08T10:00:00Z"));
    private final AtomicReference<MfaMethod> storedMethod = new AtomicReference<>();
    private final AtomicReference<TotpSecret> storedSecret = new AtomicReference<>();

    private TotpSecretRepository totpSecretRepository;
    private MfaMethodRepository mfaMethodRepository;
    private MfaSessionRepository mfaSessionRepository;
    private LoginAttemptHistoryService loginAttemptHistoryService;
    private TokenCodec tokenCodec;
    private TotpService service;

    @BeforeEach
    void setUp() {
        totpSecretRepository = mock(TotpSecretRepository.class);
        mfaMethodRepository = mock(MfaMethodRepository.class);
        mfaSessionRepository = mock(MfaSessionRepository.class);
        UserAccountRepository userAccountRepository = mock(UserAccountRepository.class);
        loginAttemptHistoryService = mock(LoginAttemptHistoryService.class);
        tokenCodec = mock(TokenCodec.class);

        UserAccount account = UserAccount.register("trader@example.com", "Trader", clock.instant());
        account.verifyEmail(clock.instant());
        when(userAccountRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(account));

        when(totpSecretRepository.findByUserId(userId)).thenAnswer(invocation -> Optional.ofNullable(storedSecret.get()));
        when(totpSecretRepository.save(any(TotpSecret.class))).thenAnswer(invocation -> {
            storedSecret.set(invocation.getArgument(0));
            return invocation.getArgument(0);
        });
        when(mfaMethodRepository.findByUserIdAndType(userId, MfaType.TOTP))
            .thenAnswer(invocation -> Optional.ofNullable(storedMethod.get()));
        when(mfaMethodRepository.save(any(MfaMethod.class))).thenAnswer(invocation -> {
            storedMethod.set(invocation.getArgument(0));
            return invocation.getArgument(0);
        });

        service = new TotpService(
            totpSecretRepository,
            mock(TotpBackupCodeRepository.class),
            mfaMethodRepository,
            mfaSessionRepository,
            userAccountRepository,
            mock(UserSessionRepository.class),
            mock(RoleGrantRepository.class),
            loginAttemptHistoryService,
            mock(SecurityAuditService.class),
            tokenCodec,
            clock,
            "unit-test-totp-encryption-key-of-enough-length"
        );
    }

    @Test
    void codeUsedToConfirmSetupCannotAuthorizeASensitiveAction() {
        String secret = enableTotp();
        String sameCode = codeAt(secret, 0);

        assertThatThrownBy(() -> service.verifySensitiveAction(userId, sameCode, CONTEXT))
            .isInstanceOf(AuthValidationException.class)
            .hasMessageContaining("already been used");

        clock.advance(Duration.ofSeconds(30));
        assertThatCode(() -> service.verifySensitiveAction(userId, codeAt(secret, 0), CONTEXT))
            .doesNotThrowAnyException();
    }

    @Test
    void olderCodeInsideTheWindowIsRefusedOnceANewerOneWasAccepted() {
        String secret = enableTotp();
        clock.advance(Duration.ofSeconds(30));
        // The window accepts the previous, current and next step: use the next one first.
        service.verifySensitiveAction(userId, codeAt(secret, 1), CONTEXT);

        assertThatThrownBy(() -> service.verifySensitiveAction(userId, codeAt(secret, 0), CONTEXT))
            .hasMessageContaining("already been used");
        assertThatThrownBy(() -> service.verifySensitiveAction(userId, codeAt(secret, -1), CONTEXT))
            .hasMessageContaining("already been used");
    }

    @Test
    void disablingRequiresAFreshCode() {
        String secret = enableTotp();

        assertThatThrownBy(() -> service.disable(userId, codeAt(secret, 0), CONTEXT))
            .hasMessageContaining("already been used");
        assertThat(storedMethod.get().status()).isEqualTo(MfaStatus.ENABLED);

        clock.advance(Duration.ofSeconds(30));
        service.disable(userId, codeAt(secret, 0), CONTEXT);
        assertThat(storedMethod.get().status()).isEqualTo(MfaStatus.DISABLED);
    }

    @Test
    void wrongCodeIsStillReportedAsInvalid() {
        enableTotp();
        clock.advance(Duration.ofSeconds(30));

        assertThatThrownBy(() -> service.verifySensitiveAction(userId, "000000", CONTEXT))
            .hasMessage("TOTP code is invalid");
    }

    @Test
    void replayedLoginChallengeIsRecordedAsAFailedLogin() {
        String secret = enableTotp();
        when(tokenCodec.hash(anyString())).thenReturn("a".repeat(64));
        when(mfaSessionRepository.findByTokenHash("a".repeat(64)))
            .thenReturn(Optional.of(MfaSession.create(userId, "a".repeat(64), clock.instant())));

        assertThatThrownBy(() -> service.completeChallenge("mfa-session", codeAt(secret, 0), CONTEXT))
            .hasMessageContaining("already been used");
        verify(loginAttemptHistoryService).record(eq(userId), eq("trader@example.com"), eq(false), eq("replayed TOTP code"), any());
    }

    @Test
    void totpCanBeEnabledAgainAfterItWasDisabled() {
        String firstSecret = enableTotp();
        clock.advance(Duration.ofSeconds(30));
        service.disable(userId, codeAt(firstSecret, 0), CONTEXT);

        TotpSetupResult second = service.beginSetup(userId, CONTEXT);

        // The single (user, TOTP) row is reused instead of inserting a duplicate.
        verify(mfaMethodRepository, times(1)).save(any(MfaMethod.class));
        assertThat(storedMethod.get().status()).isEqualTo(MfaStatus.PENDING);
        assertThat(storedMethod.get().lastUsedCounter()).isNull();
        // The new secret's code for the step the old secret last used is still fresh.
        service.confirmSetup(userId, codeAt(second.secret(), 0), CONTEXT);
        assertThat(storedMethod.get().status()).isEqualTo(MfaStatus.ENABLED);
    }

    @Test
    void checkingACodeWithoutConsumingItLeavesTheCounterAlone() {
        String secret = enableTotp();
        Long counter = storedMethod.get().lastUsedCounter();

        assertThat(service.verifyTotp(secret, codeAt(secret, 0))).isTrue();
        assertThat(storedMethod.get().lastUsedCounter()).isEqualTo(counter);
        verify(mfaMethodRepository, never()).delete(any());
    }

    private String enableTotp() {
        TotpSetupResult setup = service.beginSetup(userId, CONTEXT);
        service.confirmSetup(userId, codeAt(setup.secret(), 0), CONTEXT);
        assertThat(storedMethod.get().status()).isEqualTo(MfaStatus.ENABLED);
        return setup.secret();
    }

    /** RFC 6238 code for the current time step plus {@code stepOffset}. */
    private String codeAt(String base32Secret, int stepOffset) {
        long counter = clock.instant().getEpochSecond() / 30 + stepOffset;
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(base32Decode(base32Secret), "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(counter).array());
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                | ((hash[offset + 1] & 0xFF) << 16)
                | ((hash[offset + 2] & 0xFF) << 8)
                | (hash[offset + 3] & 0xFF);
            return String.format("%06d", binary % 1_000_000);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static byte[] base32Decode(String encoded) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        byte[] result = new byte[encoded.length() * 5 / 8];
        int buffer = 0;
        int bitsLeft = 0;
        int index = 0;
        for (char character : encoded.toCharArray()) {
            buffer = (buffer << 5) | alphabet.indexOf(character);
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                bitsLeft -= 8;
                result[index++] = (byte) ((buffer >> bitsLeft) & 0xFF);
            }
        }
        return result;
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
