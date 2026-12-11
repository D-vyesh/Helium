package com.helium.core.app.api.email;

/**
 * Internal email delivery transport implemented by SMTP and Resend adapters.
 */
interface EmailTransport {

    String providerName();

    boolean isConfigured();

    String describeFrom();

    void send(String to, String subject, EmailTemplates.RenderedEmail content);
}
