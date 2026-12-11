package com.helium.core.app.api.email;

import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Properties;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * SMTP email transport backed by Spring Boot's {@link JavaMailSender}, emitting RFC 5322
 * {@code multipart/alternative} messages with domain-aligned {@code Message-ID} headers.
 */
@Component
public class SmtpEmailService implements EmailTransport {

    private final EmailProperties props;
    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final String smtpHost;
    private final int smtpPort;
    private final String smtpUsername;

    public SmtpEmailService(
        EmailProperties props,
        ObjectProvider<JavaMailSender> mailSenderProvider,
        @Value("${spring.mail.host:}") String smtpHost,
        @Value("${spring.mail.port:587}") int smtpPort,
        @Value("${spring.mail.username:}") String smtpUsername
    ) {
        this.props = props;
        this.mailSenderProvider = mailSenderProvider;
        this.smtpHost = smtpHost == null ? "" : smtpHost.trim();
        this.smtpPort = smtpPort;
        this.smtpUsername = smtpUsername == null ? "" : smtpUsername.trim();
    }

    @Override
    public String providerName() {
        return "smtp";
    }

    @Override
    public boolean isConfigured() {
        return !smtpHost.isBlank()
            && !resolvedFromAddress().isBlank()
            && mailSenderProvider.getIfAvailable() != null;
    }

    @Override
    public String describeFrom() {
        String from = resolvedFromAddress();
        if (smtpHost.isBlank() || from.isBlank()) {
            return "unconfigured";
        }
        return "%s <%s> via %s:%d".formatted(props.fromName(), from, smtpHost, smtpPort);
    }

    String resolvedFromAddress() {
        String configuredFrom = props.fromAddress();
        if (configuredFrom != null && !configuredFrom.isBlank()) {
            return configuredFrom.trim();
        }
        return smtpUsername;
    }

    static String extractDomain(String emailAddress) {
        int at = emailAddress == null ? -1 : emailAddress.lastIndexOf('@');
        if (at > 0 && at + 1 < emailAddress.length()) {
            String candidate = emailAddress.substring(at + 1).trim();
            if (candidate.contains(".")) {
                return candidate;
            }
        }
        return "helium.divyesh.site";
    }

    @Override
    public void send(String to, String subject, EmailTemplates.RenderedEmail content) {
        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
        if (mailSender == null || smtpHost.isBlank()) {
            throw new IllegalStateException("SMTP host/JavaMailSender is not configured");
        }
        String fromAddress = resolvedFromAddress();
        if (fromAddress.isBlank()) {
            throw new IllegalStateException("HELIUM_EMAIL_FROM or HELIUM_SMTP_USERNAME must be set for SMTP delivery");
        }

        Session session = (mailSender instanceof JavaMailSenderImpl impl)
            ? impl.getSession()
            : Session.getInstance(new Properties());

        try {
            MimeMessage message = new DomainMessageIdMimeMessage(session, extractDomain(fromAddress));
            MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(fromAddress, props.fromName());
            helper.setReplyTo(fromAddress, props.fromName());
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setSentDate(new Date());

            MimeMultipart alternative = new MimeMultipart("alternative");

            MimeBodyPart plainPart = new MimeBodyPart();
            plainPart.setText(content.plainText(), StandardCharsets.UTF_8.name(), "plain");
            alternative.addBodyPart(plainPart);

            MimeBodyPart htmlPart = new MimeBodyPart();
            htmlPart.setText(content.html(), StandardCharsets.UTF_8.name(), "html");
            alternative.addBodyPart(htmlPart);

            message.setContent(alternative);
            message.saveChanges();
            mailSender.send(message);
        } catch (MessagingException | UnsupportedEncodingException ex) {
            throw new IllegalStateException("Failed to build MIME email for " + to + ": " + ex.getMessage(), ex);
        }
    }

    static final class DomainMessageIdMimeMessage extends MimeMessage {
        private final String domain;

        DomainMessageIdMimeMessage(Session session, String domain) {
            super(session);
            this.domain = domain;
        }

        @Override
        protected void updateMessageID() throws MessagingException {
            setHeader("Message-ID", "<" + UUID.randomUUID() + "@" + domain + ">");
        }
    }
}
