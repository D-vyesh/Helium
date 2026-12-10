package com.helium.core.app.api.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;

class SmtpEmailServiceTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<JavaMailSender> providerOf(JavaMailSender sender) {
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        return provider;
    }

    @Test
    void sendsMimeHtmlMessageFallingBackToSmtpUsernameWhenFromAddressBlank() throws Exception {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        EmailProperties props = new EmailProperties("", "HELIUM Exchange", "https://helium.divyesh.site", true);
        SmtpEmailService service = new SmtpEmailService(
            props,
            providerOf(mailSender),
            "smtp.gmail.com",
            587,
            "no.reply.capitalup@gmail.com"
        );

        assertThat(service.isConfigured()).isTrue();
        assertThat(service.describeFrom()).isEqualTo("HELIUM Exchange <no.reply.capitalup@gmail.com> via smtp.gmail.com:587");

        service.send("alice@example.com", "Verify your HELIUM account", "<a href=\"https://helium.divyesh.site/email-verification?token=abc\">Verify</a>");

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());
        MimeMessage sent = captor.getValue();
        assertThat(sent.getSubject()).isEqualTo("Verify your HELIUM account");
        assertThat(sent.getFrom()[0].toString()).contains("no.reply.capitalup@gmail.com");
        assertThat(sent.getAllRecipients()[0].toString()).isEqualTo("alice@example.com");
        assertThat(sent.getContent().toString()).contains("https://helium.divyesh.site/email-verification?token=abc");
    }

    @Test
    void reportsUnconfiguredWhenHostOrMailSenderMissing() {
        SmtpEmailService noHost = new SmtpEmailService(
            new EmailProperties("no-reply@example.com", "HELIUM Exchange", null, true),
            providerOf(mock(JavaMailSender.class)),
            "",
            587,
            "user@gmail.com"
        );
        SmtpEmailService noSender = new SmtpEmailService(
            new EmailProperties("no-reply@example.com", "HELIUM Exchange", null, true),
            providerOf(null),
            "smtp.gmail.com",
            587,
            "user@gmail.com"
        );

        assertThat(noHost.isConfigured()).isFalse();
        assertThat(noSender.isConfigured()).isFalse();
    }
}
