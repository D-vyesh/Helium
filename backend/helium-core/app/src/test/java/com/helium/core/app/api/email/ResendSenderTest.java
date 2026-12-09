package com.helium.core.app.api.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.helium.core.app.api.ApiConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class ResendSenderTest {
    @Test
    void usesConfiguredFromAddressAndName() {
        ResendEmailService service = new ResendEmailService(
            new EmailProperties("no-reply@example.com", "HELIUM Exchange", null, true), mock(EmailTemplates.class), RestClient.builder(), "key"
        );
        assertThat(service.sender()).isEqualTo("HELIUM Exchange <no-reply@example.com>");
    }

    @Test
    void fallsBackToResendTestSenderWhenUnset() {
        ResendEmailService service = new ResendEmailService(
            new EmailProperties("", null, null, true), mock(EmailTemplates.class), RestClient.builder(), "key"
        );
        assertThat(service.sender()).isEqualTo("Helium <onboarding@resend.dev>");
    }

    @Test
    void corsOriginPatternsAreSplitAndTrimmed() {
        assertThat(ApiConfiguration.parseOriginPatterns(" https://app.example.com , http://localhost:*,,"))
            .containsExactly("https://app.example.com", "http://localhost:*");
    }
}
