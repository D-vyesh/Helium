package com.helium.core.authuser.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class RegistrationScreeningTest {
    private final UUID userId = UUID.randomUUID();
    private RegistrationTransactionService transactionService;
    private RegistrationScreeningPort screeningPort;
    private ObjectProvider<RegistrationScreeningPort> provider;
    private RegistrationService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        PasswordHasher hasher = mock(PasswordHasher.class);
        when(hasher.hash(anyString())).thenReturn("$argon2id$hash");
        TokenCodec tokenCodec = mock(TokenCodec.class);
        when(tokenCodec.generate()).thenReturn(new TokenValue("raw-token", "a".repeat(64)));
        transactionService = mock(RegistrationTransactionService.class);
        when(transactionService.register(anyString(), anyString(), anyString(), anyString(), any())).thenReturn(userId);
        screeningPort = mock(RegistrationScreeningPort.class);
        provider = mock(ObjectProvider.class);
        service = new RegistrationService(hasher, tokenCodec, transactionService, mock(EmailService.class), provider);
    }

    @Test
    void flaggedRegistrationIsHeldForReview() {
        when(provider.getIfAvailable()).thenReturn(screeningPort);
        when(screeningPort.requiresReview(eq(userId), eq("new@example.com"), any())).thenReturn(true);

        service.register(command());

        verify(transactionService).holdForComplianceReview(eq(userId), any());
    }

    @Test
    void cleanRegistrationIsNotHeld() {
        when(provider.getIfAvailable()).thenReturn(screeningPort);

        service.register(command());

        verify(transactionService, never()).holdForComplianceReview(any(), any());
    }

    @Test
    void withoutAScreeningImplementationNothingIsScreened() {
        service.register(command());

        verify(transactionService, never()).holdForComplianceReview(any(), any());
    }

    private static RegistrationCommand command() {
        return new RegistrationCommand("new@example.com", "New User", "Correct-Horse-Battery-9!", SecurityContextData.system(), "https://app.example");
    }
}
