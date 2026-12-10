package com.helium.core.app.api.email;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * SMTP email transport backed by Spring Boot's {@link JavaMailSender}.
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

    @Override
    public void send(String to, String subject, String htmlBody) {
        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
        if (mailSender == null || smtpHost.isBlank()) {
            throw new IllegalStateException("SMTP host/JavaMailSender is not configured");
        }
        String fromAddress = resolvedFromAddress();
        if (fromAddress.isBlank()) {
            throw new IllegalStateException("HELIUM_EMAIL_FROM or HELIUM_SMTP_USERNAME must be set for SMTP delivery");
        }

        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(fromAddress, props.fromName());
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(htmlBody, true);
            mailSender.send(message);
        } catch (MessagingException | UnsupportedEncodingException ex) {
            throw new IllegalStateException("Failed to build MIME email for " + to + ": " + ex.getMessage(), ex);
        }
    }
}
