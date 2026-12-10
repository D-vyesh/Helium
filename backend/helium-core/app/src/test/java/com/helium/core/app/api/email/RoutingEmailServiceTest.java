package com.helium.core.app.api.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class RoutingEmailServiceTest {

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    @Test
    void autoFallsBackToSmtpWhenResendNotConfigured() {
        ResendEmailService resend = mock(ResendEmailService.class);
        when(resend.providerName()).thenReturn("resend");
        when(resend.isConfigured()).thenReturn(false);

        SmtpEmailService smtp = mock(SmtpEmailService.class);
        when(smtp.providerName()).thenReturn("smtp");
        when(smtp.isConfigured()).thenReturn(true);

        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        RoutingEmailService routing = new RoutingEmailService(
            new EmailProperties("no.reply.capitalup@gmail.com", "HELIUM Exchange", "https://helium.divyesh.site/", true, "auto", null),
            new EmailTemplates(),
            resend,
            smtp,
            providerOf(meters)
        );

        routing.sendVerificationEmail("user@example.com", "Alice", "https://helium.divyesh.site/email-verification?token=tok");

        verify(smtp).send(
            eq("user@example.com"),
            eq("Verify your HELIUM account"),
            contains("https://helium.divyesh.site/email-verification?token=tok")
        );
        verify(resend, never()).send(anyString(), anyString(), anyString());
        assertThat(meters.counter("helium_email_delivery_total", "provider", "smtp", "outcome", "sent").count()).isEqualTo(1.0);
    }

    @Test
    void explicitSmtpOverridesConfiguredResend() {
        ResendEmailService resend = mock(ResendEmailService.class);
        when(resend.providerName()).thenReturn("resend");
        when(resend.isConfigured()).thenReturn(true);

        SmtpEmailService smtp = mock(SmtpEmailService.class);
        when(smtp.providerName()).thenReturn("smtp");
        when(smtp.isConfigured()).thenReturn(true);

        RoutingEmailService routing = new RoutingEmailService(
            new EmailProperties("no.reply.capitalup@gmail.com", "HELIUM Exchange", "https://helium.divyesh.site", true, "smtp", new EmailProperties.Resend("re_key", null)),
            new EmailTemplates(),
            resend,
            smtp,
            providerOf((MeterRegistry) null)
        );

        routing.sendPasswordResetEmail("user@example.com", "Alice", "https://helium.divyesh.site/reset?token=r1");

        verify(smtp).send(eq("user@example.com"), eq("Reset your HELIUM password"), contains("https://helium.divyesh.site/reset?token=r1"));
        verify(resend, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    void skipsSendingWhenDisabledAndRecordsMetric() {
        ResendEmailService resend = mock(ResendEmailService.class);
        SmtpEmailService smtp = mock(SmtpEmailService.class);
        SimpleMeterRegistry meters = new SimpleMeterRegistry();

        RoutingEmailService routing = new RoutingEmailService(
            new EmailProperties("no.reply.capitalup@gmail.com", "HELIUM Exchange", "https://helium.divyesh.site", false, "smtp", null),
            new EmailTemplates(),
            resend,
            smtp,
            providerOf(meters)
        );

        routing.sendVerificationEmail("user@example.com", "Alice", "https://helium.divyesh.site/email-verification?token=tok");

        verify(smtp, never()).send(anyString(), anyString(), anyString());
        verify(resend, never()).send(anyString(), anyString(), anyString());
        assertThat(meters.counter("helium_email_delivery_total", "provider", "disabled", "outcome", "skipped").count()).isEqualTo(1.0);
    }

    @Test
    void recordsMisconfiguredAndFailedDeliveriesWithoutThrowing() {
        ResendEmailService resend = mock(ResendEmailService.class);
        when(resend.providerName()).thenReturn("resend");
        when(resend.isConfigured()).thenReturn(false);

        SmtpEmailService smtp = mock(SmtpEmailService.class);
        when(smtp.providerName()).thenReturn("smtp");
        when(smtp.isConfigured()).thenReturn(false);

        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        RoutingEmailService misconfigured = new RoutingEmailService(
            new EmailProperties("no.reply.capitalup@gmail.com", "HELIUM Exchange", "https://helium.divyesh.site", true, "auto", null),
            new EmailTemplates(),
            resend,
            smtp,
            providerOf(meters)
        );
        misconfigured.sendWelcomeEmail("user@example.com", "Alice");
        assertThat(meters.counter("helium_email_delivery_total", "provider", "auto", "outcome", "misconfigured").count()).isEqualTo(1.0);

        when(smtp.isConfigured()).thenReturn(true);
        doThrow(new IllegalStateException("SMTP 535 auth failed")).when(smtp).send(anyString(), anyString(), anyString());
        misconfigured.sendGovernanceNotificationEmail("admin@example.com", "Admin", "WITHDRAWAL", "req-1");
        assertThat(meters.counter("helium_email_delivery_total", "provider", "smtp", "outcome", "failed").count()).isEqualTo(1.0);
    }

    @Test
    void bindsEmailPropertiesAndNormalizesTrailingSlash() {
        new ApplicationContextRunner()
            .withUserConfiguration(PropertiesTestConfig.class)
            .withPropertyValues(
                "helium.email.enabled=true",
                "helium.email.provider=SMTP",
                "helium.email.from-address=no.reply.capitalup@gmail.com",
                "helium.email.from-name=HELIUM Exchange",
                "helium.email.base-url=https://helium.divyesh.site/",
                "helium.email.resend.api-key=re_123"
            )
            .run(context -> {
                EmailProperties bound = context.getBean(EmailProperties.class);
                assertThat(bound.enabled()).isTrue();
                assertThat(bound.provider()).isEqualTo("smtp");
                assertThat(bound.fromAddress()).isEqualTo("no.reply.capitalup@gmail.com");
                assertThat(bound.baseUrl()).isEqualTo("https://helium.divyesh.site");
                assertThat(bound.resend().apiKey()).isEqualTo("re_123");
            });
    }

    @EnableConfigurationProperties(EmailProperties.class)
    static class PropertiesTestConfig {
    }
}
