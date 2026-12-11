package com.helium.core.app.api.email;

import com.helium.core.authuser.application.EmailService;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

/**
 * Primary {@link EmailService} routing transactional mail to the configured transport
 * ({@code resend}, {@code smtp}, {@code auto}, or {@code disabled}) with metrics.
 */
@Service
public class RoutingEmailService implements EmailService {

    private static final Logger log = LoggerFactory.getLogger(RoutingEmailService.class);

    private final EmailProperties props;
    private final EmailTemplates templates;
    private final ResendEmailService resendTransport;
    private final SmtpEmailService smtpTransport;
    private final ObjectProvider<MeterRegistry> meterRegistryProvider;

    public RoutingEmailService(
        EmailProperties props,
        EmailTemplates templates,
        ResendEmailService resendTransport,
        SmtpEmailService smtpTransport,
        ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        this.props = props;
        this.templates = templates;
        this.resendTransport = resendTransport;
        this.smtpTransport = smtpTransport;
        this.meterRegistryProvider = meterRegistryProvider;
    }

    @Override
    @Async
    public void sendVerificationEmail(String toEmail, String displayName, String verificationUrl) {
        dispatch(
            toEmail,
            "Verify your Helium email",
            () -> templates.verificationEmail(displayName, verificationUrl, props.linksEnabled()),
            "Verification email url=" + verificationUrl
        );
    }

    @Override
    @Async
    public void sendPasswordResetEmail(String toEmail, String displayName, String resetUrl) {
        dispatch(
            toEmail,
            "Reset your Helium password",
            () -> templates.passwordResetEmail(displayName, resetUrl, props.linksEnabled()),
            "Password reset email url=" + resetUrl
        );
    }

    @Override
    @Async
    public void sendWelcomeEmail(String toEmail, String displayName) {
        dispatch(
            toEmail,
            "Welcome to Helium",
            () -> templates.welcomeEmail(displayName),
            "Welcome email"
        );
    }

    @Override
    @Async
    public void sendSecurityAlertEmail(String toEmail, String displayName, String eventDescription, String ipAddress) {
        dispatch(
            toEmail,
            "Helium account security notice",
            () -> templates.securityAlertEmail(displayName, eventDescription, ipAddress),
            "Security alert event=" + eventDescription
        );
    }

    @Override
    @Async
    public void sendWithdrawalConfirmationEmail(
        String toEmail,
        String displayName,
        String confirmationUrl,
        String assetCode,
        String amount,
        String destinationAddress
    ) {
        dispatch(
            toEmail,
            "Confirm your Helium withdrawal",
            () -> templates.withdrawalConfirmationEmail(
                displayName,
                confirmationUrl,
                assetCode,
                amount,
                destinationAddress,
                props.linksEnabled()
            ),
            "Withdrawal confirmation email asset=" + assetCode
        );
    }

    @Override
    @Async
    public void sendGovernanceNotificationEmail(String toEmail, String displayName, String requestType, String requestId) {
        dispatch(
            toEmail,
            "Helium governance review: " + requestType,
            () -> templates.governanceNotificationEmail(displayName, requestType, requestId),
            "Governance notification requestType=" + requestType + " requestId=" + requestId
        );
    }

    static EmailTransport resolveTransport(
        EmailProperties props,
        ResendEmailService resendTransport,
        SmtpEmailService smtpTransport
    ) {
        return switch (props.provider()) {
            case "disabled" -> null;
            case "resend" -> resendTransport;
            case "smtp" -> smtpTransport;
            case "auto" -> {
                if (resendTransport.isConfigured()) {
                    yield resendTransport;
                }
                if (smtpTransport.isConfigured()) {
                    yield smtpTransport;
                }
                yield null;
            }
            default -> {
                log.error("Unsupported HELIUM_EMAIL_PROVIDER value '{}'; expected auto, smtp, resend, or disabled", props.provider());
                yield null;
            }
        };
    }

    private void dispatch(
        String toEmail,
        String subject,
        Supplier<EmailTemplates.RenderedEmail> contentSupplier,
        String disabledSummary
    ) {
        if (!props.enabled() || "disabled".equals(props.provider())) {
            log.info("[EMAIL-DISABLED] {} to={}", disabledSummary, toEmail);
            recordOutcome("disabled", "skipped");
            return;
        }
        EmailTransport transport = resolveTransport(props, resendTransport, smtpTransport);
        if (transport == null) {
            log.error(
                "Email delivery failed to={} subject={}: email is enabled (provider={}) but neither Resend API key nor SMTP host is configured",
                toEmail,
                subject,
                props.provider()
            );
            recordOutcome(props.provider(), "misconfigured");
            return;
        }
        if (!transport.isConfigured()) {
            log.error(
                "Email delivery failed to={} subject={}: provider={} is selected but not configured",
                toEmail,
                subject,
                transport.providerName()
            );
            recordOutcome(transport.providerName(), "misconfigured");
            return;
        }

        try {
            transport.send(toEmail, subject, contentSupplier.get());
            log.info(
                "Email sent via provider={} to={} subject={} externalLinks={}",
                transport.providerName(),
                toEmail,
                subject,
                props.linksEnabled()
            );
            recordOutcome(transport.providerName(), "sent");
        } catch (Exception ex) {
            log.error(
                "Failed to send email via provider={} to={} subject={}: {}",
                transport.providerName(),
                toEmail,
                subject,
                ex.getMessage(),
                ex
            );
            recordOutcome(transport.providerName(), "failed");
        }
    }

    private void recordOutcome(String provider, String outcome) {
        MeterRegistry registry = meterRegistryProvider.getIfAvailable();
        if (registry != null) {
            registry.counter("helium_email_delivery_total", "provider", provider, "outcome", outcome).increment();
        }
    }

    /** Separate non-proxied listener so JDK dynamic @Async proxying on RoutingEmailService stays clean. */
    @Component
    static class StartupDiagnostics {

        private final EmailProperties props;
        private final ResendEmailService resendTransport;
        private final SmtpEmailService smtpTransport;

        StartupDiagnostics(
            EmailProperties props,
            ResendEmailService resendTransport,
            SmtpEmailService smtpTransport
        ) {
            this.props = props;
            this.resendTransport = resendTransport;
            this.smtpTransport = smtpTransport;
        }

        @EventListener(ApplicationReadyEvent.class)
        public void logEmailConfiguration() {
            if (!props.enabled() || "disabled".equals(props.provider())) {
                log.warn(
                    "Email delivery is DISABLED (enabled={}, provider={}). Verification and alert emails will only be logged.",
                    props.enabled(),
                    props.provider()
                );
                return;
            }
            EmailTransport transport = resolveTransport(props, resendTransport, smtpTransport);
            if (transport == null || !transport.isConfigured()) {
                log.error(
                    "Email delivery is ENABLED (provider={}) but no configured transport is available. Verification and alert emails will fail until SMTP or Resend credentials are provided.",
                    props.provider()
                );
                return;
            }
            log.info(
                "Email delivery initialized: provider={}, from={}, baseUrl={}, externalLinks={}",
                transport.providerName(),
                transport.describeFrom(),
                props.baseUrl(),
                props.linksEnabled()
            );
        }
    }
}
