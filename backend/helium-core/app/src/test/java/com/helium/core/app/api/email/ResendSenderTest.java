package com.helium.core.app.api.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withForbiddenRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.helium.core.app.api.ApiConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ResendSenderTest {
    @Test
    void usesConfiguredFromAddressAndName() {
        ResendEmailService service = new ResendEmailService(
            new EmailProperties("no-reply@example.com", "HELIUM Exchange", null, true),
            RestClient.builder().build(),
            "key"
        );
        assertThat(service.sender()).isEqualTo("HELIUM Exchange <no-reply@example.com>");
    }

    @Test
    void fallsBackToResendTestSenderWhenUnset() {
        ResendEmailService service = new ResendEmailService(
            new EmailProperties("", null, null, true),
            RestClient.builder().build(),
            "key"
        );
        assertThat(service.sender()).isEqualTo("Helium <onboarding@resend.dev>");
    }

    @Test
    void postsExpectedPayloadAndSurfacesHttpErrorDetails() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.resend.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        EmailProperties props = new EmailProperties(
            "no-reply@divyesh.site",
            "Helium",
            "https://helium.divyesh.site/",
            true,
            "resend",
            new EmailProperties.Resend("re_test_123", "https://api.resend.com")
        );
        ResendEmailService service = new ResendEmailService(props, builder.build(), "re_test_123");

        server.expect(requestTo("https://api.resend.com/emails"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer re_test_123"))
            .andExpect(jsonPath("$.from").value("Helium <no-reply@divyesh.site>"))
            .andExpect(jsonPath("$.to[0]").value("user@example.com"))
            .andExpect(jsonPath("$.subject").value("Verify your Helium email"))
            .andExpect(jsonPath("$.text").value("Plain text body"))
            .andExpect(jsonPath("$.html").value("<p>Verify</p>"))
            .andRespond(withSuccess("{\"id\":\"email_123\"}", MediaType.APPLICATION_JSON));

        service.send(
            "user@example.com",
            "Verify your Helium email",
            new EmailTemplates.RenderedEmail("Plain text body", "<p>Verify</p>")
        );
        server.verify();

        server.reset();
        server.expect(requestTo("https://api.resend.com/emails"))
            .andRespond(withForbiddenRequest().body("{\"message\":\"Domain not verified\"}").contentType(MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> service.send(
            "user@example.com",
            "Subject",
            new EmailTemplates.RenderedEmail("Body", "<p>Body</p>")
        ))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("403")
            .hasMessageContaining("Domain not verified");
        server.verify();
    }

    @Test
    void corsOriginPatternsAreSplitAndTrimmed() {
        assertThat(ApiConfiguration.parseOriginPatterns(" https://app.example.com , http://localhost:*,,"))
            .containsExactly("https://app.example.com", "http://localhost:*");
    }
}
