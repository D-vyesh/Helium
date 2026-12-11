package com.helium.core.app.api.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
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
    void sendsMultipartAlternativeMessageWithDomainAlignedMessageIdAndVerificationCode() throws Exception {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        EmailProperties props = new EmailProperties("", "Helium", "https://helium.divyesh.site", true);
        SmtpEmailService service = new SmtpEmailService(
            props,
            providerOf(mailSender),
            "smtp.gmail.com",
            587,
            "no.reply.capitalup@gmail.com"
        );

        assertThat(service.isConfigured()).isTrue();
        assertThat(service.describeFrom()).isEqualTo("Helium <no.reply.capitalup@gmail.com> via smtp.gmail.com:587");

        EmailTemplates templates = new EmailTemplates();
        EmailTemplates.RenderedEmail rendered = templates.verificationEmail(
            "Divyesh",
            "https://helium.divyesh.site/email-verification?token=tok_abc123456",
            true
        );

        service.send("alice@example.com", "Verify your Helium email", rendered);

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());
        MimeMessage sent = captor.getValue();

        assertThat(sent.getSubject()).isEqualTo("Verify your Helium email");
        assertThat(sent.getFrom()[0].toString()).contains("Helium").contains("no.reply.capitalup@gmail.com");
        assertThat(sent.getAllRecipients()[0].toString()).isEqualTo("alice@example.com");
        assertThat(sent.getMessageID()).matches("<[0-9a-f\\-]+@gmail\\.com>");
        assertThat(sent.getContentType()).startsWith("multipart/alternative");

        MimeMultipart multipart = (MimeMultipart) sent.getContent();
        assertThat(multipart.getCount()).isEqualTo(2);
        assertThat(multipart.getBodyPart(0).getContentType()).startsWith("text/plain");
        assertThat(multipart.getBodyPart(0).getContent().toString())
            .contains("tok_abc123456")
            .contains("https://helium.divyesh.site/email-verification?token=tok_abc123456");
        assertThat(multipart.getBodyPart(1).getContentType()).startsWith("text/html");
        assertThat(multipart.getBodyPart(1).getContent().toString())
            .contains("tok_abc123456")
            .contains("https://helium.divyesh.site/email-verification?token=tok_abc123456");
    }

    @Test
    void omitsExternalLinksWhenDisabledWhilePreservingVerificationCode() {
        EmailTemplates templates = new EmailTemplates();
        EmailTemplates.RenderedEmail codeOnly = templates.verificationEmail(
            "Divyesh",
            "https://helium.divyesh.site/email-verification?token=tok_code_only_999",
            false
        );

        assertThat(codeOnly.plainText())
            .contains("tok_code_only_999")
            .doesNotContain("helium.divyesh.site");
        assertThat(codeOnly.html())
            .contains("tok_code_only_999")
            .doesNotContain("helium.divyesh.site");
    }

    @Test
    void reportsUnconfiguredWhenHostOrMailSenderMissing() {
        SmtpEmailService noHost = new SmtpEmailService(
            new EmailProperties("no-reply@example.com", "Helium", null, true),
            providerOf(mock(JavaMailSender.class)),
            "",
            587,
            "user@gmail.com"
        );
        SmtpEmailService noSender = new SmtpEmailService(
            new EmailProperties("no-reply@example.com", "Helium", null, true),
            providerOf(null),
            "smtp.gmail.com",
            587,
            "user@gmail.com"
        );

        assertThat(noHost.isConfigured()).isFalse();
        assertThat(noSender.isConfigured()).isFalse();
    }
}
