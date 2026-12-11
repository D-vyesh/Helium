package com.helium.core.app.api.email;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Component;

/**
 * Multipart plain-text + light transactional HTML email templates optimized for inbox deliverability.
 */
@Component
public class EmailTemplates {

    public record RenderedEmail(String plainText, String html) {}

    public RenderedEmail verificationEmail(String displayName, String verificationUrl, boolean includeExternalLinks) {
        String safeName = fallbackName(displayName);
        String token = extractQueryToken(verificationUrl);

        StringBuilder plain = new StringBuilder();
        plain.append("Hi ").append(safeName).append(",\n\n");
        plain.append("Use the verification code below to confirm your Helium email address:\n\n");
        if (!token.isBlank()) {
            plain.append(token).append("\n\n");
        }
        if (includeExternalLinks && verificationUrl != null && !verificationUrl.isBlank()) {
            plain.append("Or open this verification link:\n").append(verificationUrl).append("\n\n");
        } else {
            plain.append("Paste this verification code into the Helium verification screen to activate your account.\n\n");
        }
        plain.append("This code expires in 24 hours. If you did not request this, you can ignore this email.");

        String codeBlock = token.isBlank() ? "" : """
            <p style="color:#475569;font-size:13px;font-weight:600;margin:0 0 8px">Verification code</p>
            <div style="background:#f8fafc;border:1px solid #cbd5e1;border-radius:6px;padding:14px 16px;margin:0 0 20px;font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:14px;color:#0f172a;word-break:break-all;letter-spacing:0.02em">%s</div>
            """.formatted(escapeHtml(token));

        String html = cardTemplate(
            "Verify your email address",
            """
            <p style="color:#334155;font-size:15px;line-height:1.6;margin:0 0 16px">Hi %s,</p>
            <p style="color:#334155;font-size:15px;line-height:1.6;margin:0 0 20px">
              Please confirm your email address for Helium. Paste the verification code below into the verification screen%s.
            </p>
            %s
            <p style="color:#64748b;font-size:13px;margin:0 0 20px">This code is valid for 24 hours.</p>
            """.formatted(
                escapeHtml(safeName),
                includeExternalLinks ? ", or use the button below" : "",
                codeBlock
            ),
            includeExternalLinks ? "Verify email" : null,
            includeExternalLinks ? verificationUrl : null,
            "If you did not create a Helium account, you can safely ignore this message."
        );

        return new RenderedEmail(plain.toString(), html);
    }

    public String verificationHtml(String displayName, String verificationUrl) {
        return verificationEmail(displayName, verificationUrl, true).html();
    }

    public RenderedEmail passwordResetEmail(String displayName, String resetUrl, boolean includeExternalLinks) {
        String safeName = fallbackName(displayName);
        String token = extractQueryToken(resetUrl);

        StringBuilder plain = new StringBuilder();
        plain.append("Hi ").append(safeName).append(",\n\n");
        plain.append("We received a request to reset your Helium password.\n\n");
        if (!token.isBlank()) {
            plain.append("Reset code:\n").append(token).append("\n\n");
        }
        if (includeExternalLinks && resetUrl != null && !resetUrl.isBlank()) {
            plain.append("Reset link:\n").append(resetUrl).append("\n\n");
        }
        plain.append("This code expires in 30 minutes and can only be used once. If you did not request a reset, ignore this email.");

        String codeBlock = token.isBlank() ? "" : """
            <p style="color:#475569;font-size:13px;font-weight:600;margin:0 0 8px">Password reset code</p>
            <div style="background:#f8fafc;border:1px solid #cbd5e1;border-radius:6px;padding:14px 16px;margin:0 0 20px;font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:14px;color:#0f172a;word-break:break-all">%s</div>
            """.formatted(escapeHtml(token));

        String html = cardTemplate(
            "Reset your password",
            """
            <p style="color:#334155;font-size:15px;line-height:1.6;margin:0 0 16px">Hi %s,</p>
            <p style="color:#334155;font-size:15px;line-height:1.6;margin:0 0 20px">
              We received a request to reset your Helium password. This code expires in 30 minutes and can only be used once.
            </p>
            %s
            """.formatted(escapeHtml(safeName), codeBlock),
            includeExternalLinks ? "Reset password" : null,
            includeExternalLinks ? resetUrl : null,
            "If you did not request a password reset, no changes have been made to your account."
        );

        return new RenderedEmail(plain.toString(), html);
    }

    public String passwordResetHtml(String displayName, String resetUrl) {
        return passwordResetEmail(displayName, resetUrl, true).html();
    }

    public RenderedEmail welcomeEmail(String displayName) {
        String safeName = fallbackName(displayName);
        String plain = "Hi " + safeName + ",\n\n"
            + "Your Helium email address has been verified and your account is active.\n"
            + "We recommend enabling two-factor authentication (2FA) in your account settings.";

        String html = cardTemplate(
            "Email verified",
            """
            <p style="color:#334155;font-size:15px;line-height:1.6;margin:0 0 16px">Hi %s,</p>
            <p style="color:#334155;font-size:15px;line-height:1.6;margin:0 0 16px">
              Your Helium email address has been verified and your account is active.
            </p>
            <p style="color:#475569;font-size:14px;line-height:1.6;margin:0">
              We recommend enabling two-factor authentication (2FA) in your account settings.
            </p>
            """.formatted(escapeHtml(safeName)),
            null,
            null,
            "Thank you for using Helium."
        );
        return new RenderedEmail(plain, html);
    }

    public String welcomeHtml(String displayName) {
        return welcomeEmail(displayName).html();
    }

    public RenderedEmail securityAlertEmail(String displayName, String eventDescription, String ipAddress) {
        String safeName = fallbackName(displayName);
        String plain = "Hi " + safeName + ",\n\n"
            + "A security event was recorded on your Helium account:\n"
            + "Event: " + (eventDescription == null ? "" : eventDescription) + "\n"
            + "IP Address: " + (ipAddress == null ? "" : ipAddress) + "\n\n"
            + "If this was not you, change your password immediately.";

        String html = cardTemplate(
            "Account security notice",
            """
            <p style="color:#334155;font-size:15px;line-height:1.6;margin:0 0 16px">Hi %s,</p>
            <p style="color:#334155;font-size:15px;line-height:1.6;margin:0 0 16px">
              A security event was recorded on your Helium account:
            </p>
            <div style="background:#f8fafc;border-left:4px solid #dc2626;padding:14px 16px;margin:0 0 16px;border-radius:4px">
              <p style="color:#0f172a;font-size:14px;margin:0 0 6px"><strong>Event:</strong> %s</p>
              <p style="color:#475569;font-size:13px;margin:0"><strong>IP Address:</strong> %s</p>
            </div>
            """.formatted(escapeHtml(safeName), escapeHtml(eventDescription), escapeHtml(ipAddress)),
            null,
            null,
            "If this was not you, reset your password immediately."
        );
        return new RenderedEmail(plain, html);
    }

    public String securityAlertHtml(String displayName, String eventDescription, String ipAddress) {
        return securityAlertEmail(displayName, eventDescription, ipAddress).html();
    }

    public RenderedEmail withdrawalConfirmationEmail(
        String displayName,
        String confirmationUrl,
        String assetCode,
        String amount,
        String destinationAddress,
        boolean includeExternalLinks
    ) {
        String safeName = fallbackName(displayName);
        String token = extractQueryToken(confirmationUrl);

        StringBuilder plain = new StringBuilder();
        plain.append("Hi ").append(safeName).append(",\n\n");
        plain.append("Confirm this withdrawal only if you initiated it (expires in 15 minutes):\n");
        plain.append("Amount: ").append(amount).append(" ").append(assetCode).append("\n");
        plain.append("Destination: ").append(destinationAddress).append("\n\n");
        if (!token.isBlank()) {
            plain.append("Confirmation code:\n").append(token).append("\n\n");
        }
        if (includeExternalLinks && confirmationUrl != null && !confirmationUrl.isBlank()) {
            plain.append("Confirmation link:\n").append(confirmationUrl).append("\n\n");
        }
        plain.append("If you did not request this withdrawal, secure your account immediately.");

        String codeBlock = token.isBlank() ? "" : """
            <p style="color:#475569;font-size:13px;font-weight:600;margin:0 0 8px">Confirmation code</p>
            <div style="background:#f8fafc;border:1px solid #cbd5e1;border-radius:6px;padding:12px 14px;margin:0 0 20px;font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:14px;color:#0f172a;word-break:break-all">%s</div>
            """.formatted(escapeHtml(token));

        String html = cardTemplate(
            "Confirm your withdrawal",
            """
            <p style="color:#334155;font-size:15px;line-height:1.6;margin:0 0 16px">Hi %s,</p>
            <p style="color:#334155;font-size:15px;line-height:1.6;margin:0 0 16px">
              Confirm this request only if you initiated it. This confirmation expires in 15 minutes.
            </p>
            <div style="background:#f8fafc;border:1px solid #e2e8f0;padding:14px 16px;margin:0 0 16px;border-radius:6px">
              <p style="color:#0f172a;font-size:14px;margin:0 0 6px"><strong>Amount:</strong> %s %s</p>
              <p style="color:#475569;font-size:13px;line-height:1.5;margin:0;word-break:break-all"><strong>Destination:</strong> %s</p>
            </div>
            %s
            """.formatted(
                escapeHtml(safeName),
                escapeHtml(amount),
                escapeHtml(assetCode),
                escapeHtml(destinationAddress),
                codeBlock
            ),
            includeExternalLinks ? "Confirm withdrawal" : null,
            includeExternalLinks ? confirmationUrl : null,
            "If you did not initiate this request, secure your account immediately."
        );
        return new RenderedEmail(plain.toString(), html);
    }

    public String withdrawalConfirmationHtml(
        String displayName,
        String confirmationUrl,
        String assetCode,
        String amount,
        String destinationAddress
    ) {
        return withdrawalConfirmationEmail(displayName, confirmationUrl, assetCode, amount, destinationAddress, true).html();
    }

    public RenderedEmail governanceNotificationEmail(String displayName, String requestType, String requestId) {
        String safeName = fallbackName(displayName);
        String plain = "Hello " + safeName + ",\n\n"
            + "A new governance request of type " + requestType + " (ID: " + requestId + ") requires your review.";

        String html = cardTemplate(
            "Governance review requested",
            """
            <p style="color:#334155;font-size:15px;line-height:1.6;margin:0 0 16px">Hello %s,</p>
            <p style="color:#334155;font-size:15px;line-height:1.6;margin:0">
              A new governance request of type <strong>%s</strong> (ID: <code>%s</code>) requires your review.
            </p>
            """.formatted(escapeHtml(safeName), escapeHtml(requestType), escapeHtml(requestId)),
            null,
            null,
            "Automated Helium administrative notification."
        );
        return new RenderedEmail(plain, html);
    }

    public String governanceNotificationHtml(String displayName, String requestType, String requestId) {
        return governanceNotificationEmail(displayName, requestType, requestId).html();
    }

    static String extractQueryToken(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        int qIdx = url.indexOf('?');
        if (qIdx < 0 || qIdx + 1 >= url.length()) {
            return "";
        }
        String query = url.substring(qIdx + 1);
        int hashIdx = query.indexOf('#');
        if (hashIdx >= 0) {
            query = query.substring(0, hashIdx);
        }
        for (String param : query.split("&")) {
            int eq = param.indexOf('=');
            if (eq > 0 && "token".equals(param.substring(0, eq))) {
                String raw = param.substring(eq + 1);
                try {
                    return URLDecoder.decode(raw, StandardCharsets.UTF_8);
                } catch (IllegalArgumentException ex) {
                    return raw;
                }
            }
        }
        return "";
    }

    private static String fallbackName(String displayName) {
        return (displayName == null || displayName.isBlank()) ? "there" : displayName.trim();
    }

    private String cardTemplate(String title, String bodyContent, String ctaText, String ctaUrl, String footerText) {
        String ctaSection = "";
        if (ctaText != null && !ctaText.isBlank() && ctaUrl != null && !ctaUrl.isBlank()) {
            ctaSection = """
                <p style="margin:0 0 16px">
                  <a href="%s" style="display:inline-block;background:#0f766e;color:#ffffff;font-weight:600;font-size:14px;padding:12px 24px;border-radius:6px;text-decoration:none">%s</a>
                </p>
                <p style="color:#64748b;font-size:12px;line-height:1.5;margin:0 0 16px;word-break:break-all">
                  Direct link: %s
                </p>
                """.formatted(escapeHtml(ctaUrl), escapeHtml(ctaText), escapeHtml(ctaUrl));
        }

        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="UTF-8">
              <meta name="viewport" content="width=device-width,initial-scale=1">
              <title>%s</title>
            </head>
            <body style="margin:0;background:#f6f8fb;font-family:Arial,-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;color:#172033">
              <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="background:#f6f8fb;padding:24px 16px">
                <tr>
                  <td align="center">
                    <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="max-width:560px;background:#ffffff;border:1px solid #e6ebf2;border-radius:8px;overflow:hidden">
                      <tr>
                        <td style="background:#0f766e;color:#ffffff;padding:20px 24px;font-size:20px;font-weight:700">
                          Helium
                        </td>
                      </tr>
                      <tr>
                        <td style="padding:24px">
                          <h1 style="color:#0f172a;font-size:20px;font-weight:700;margin:0 0 16px">%s</h1>
                          %s
                          %s
                          <p style="color:#64748b;font-size:12px;line-height:1.5;margin:16px 0 0;border-top:1px solid #e2e8f0;padding-top:16px">
                            %s
                          </p>
                        </td>
                      </tr>
                    </table>
                  </td>
                </tr>
              </table>
            </body>
            </html>
            """.formatted(
                escapeHtml(title),
                escapeHtml(title),
                bodyContent,
                ctaSection,
                escapeHtml(footerText)
            );
    }

    private static String escapeHtml(String input) {
        if (input == null) return "";
        return input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#x27;");
    }
}
