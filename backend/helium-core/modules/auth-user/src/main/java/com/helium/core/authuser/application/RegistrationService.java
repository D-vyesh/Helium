package com.helium.core.authuser.application;

import org.springframework.beans.factory.ObjectProvider;
import com.helium.core.authuser.domain.UserAccount;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class RegistrationService implements RegistrationPort {
    private final PasswordHasher passwordHasher;
    private final TokenCodec tokenCodec;
    private final RegistrationTransactionService transactionService;
    private final EmailService emailService;
    private final ObjectProvider<RegistrationScreeningPort> screening;

    public RegistrationService(
        PasswordHasher passwordHasher,
        TokenCodec tokenCodec,
        RegistrationTransactionService transactionService,
        EmailService emailService,
        ObjectProvider<RegistrationScreeningPort> screening
    ) {
        this.passwordHasher = passwordHasher;
        this.tokenCodec = tokenCodec;
        this.transactionService = transactionService;
        this.emailService = emailService;
        this.screening = screening;
    }

    @Override
    public RegistrationResult register(RegistrationCommand command) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(command.securityContext(), "securityContext");
        PasswordPolicy.validate(command.password());
        String email = UserAccount.normalizeEmail(command.email());
        String displayName = command.displayName() != null ? command.displayName() : email.split("@")[0];
        String passwordHash = passwordHasher.hash(command.password());
        TokenValue token = tokenCodec.generate();

        UUID userId = transactionService.register(
            email,
            displayName,
            passwordHash,
            token.tokenHash(),
            command.securityContext()
        );

        // Screening calls an outside service, so it runs after the registration transaction commits.
        // A hit suspends the account until compliance reactivates it; the caller is not told why.
        RegistrationScreeningPort screeningPort = screening.getIfAvailable();
        if (screeningPort != null && screeningPort.requiresReview(userId, email, displayName)) {
            transactionService.holdForComplianceReview(userId, command.securityContext());
        }

        // Send verification email — token is NEVER returned to the client
        String verificationUrl = command.verificationBaseUrl() + "/email-verification?token=" + token.rawToken();
        emailService.sendVerificationEmail(email, displayName, verificationUrl);

        return new RegistrationResult(userId);
    }
}
