package com.helium.core.app.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Parameter;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.cors.CorsConfiguration;

/**
 * The origins the backend accepts by default (REST CORS and WebSocket handshakes), when
 * HELIUM_CORS_ALLOWED_ORIGIN_PATTERNS isn't set. Every site that serves the web app must be here,
 * or the browser blocks its calls to the API.
 */
class CorsOriginDefaultsTest {
    private static final Pattern DEFAULT_VALUE = Pattern.compile("^\\$\\{[A-Za-z0-9_.-]+:(.*)}$");

    @Test
    void shippedDefaultsAllowEverySiteThatServesTheWebApp() {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOriginPatterns(ApiConfiguration.parseOriginPatterns(applicationYmlDefault()));
        cors.setAllowCredentials(true);

        assertThat(cors.checkOrigin("https://helium.divyesh.site")).isEqualTo("https://helium.divyesh.site");
        assertThat(cors.checkOrigin("https://helium-neon.vercel.app")).isEqualTo("https://helium-neon.vercel.app");
        assertThat(cors.checkOrigin("http://localhost:3000")).isEqualTo("http://localhost:3000");
        assertThat(cors.checkOrigin("https://other.divyesh.site")).isNull();
        assertThat(cors.checkOrigin("https://example.com")).isNull();
    }

    @Test
    void codeFallbacksMatchTheApplicationYmlDefault() throws Exception {
        String expected = applicationYmlDefault();
        Parameter rest = ApiConfiguration.class.getDeclaredMethod("corsFilter", String.class).getParameters()[0];
        Parameter corsSource = ApiConfiguration.class.getDeclaredMethod("corsConfigurationSource", String.class).getParameters()[0];
        Parameter webSocket = WebSocketConfiguration.class.getDeclaredConstructors()[0].getParameters()[3];

        assertThat(annotationDefault(rest)).isEqualTo(expected);
        assertThat(annotationDefault(corsSource)).isEqualTo(expected);
        assertThat(annotationDefault(webSocket)).isEqualTo(expected);
    }

    private static String applicationYmlDefault() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        Properties properties = yaml.getObject();
        assertThat(properties).isNotNull();
        return defaultOf(properties.getProperty("helium.cors.allowed-origin-patterns"));
    }

    private static String annotationDefault(Parameter parameter) {
        return defaultOf(parameter.getAnnotation(Value.class).value());
    }

    private static String defaultOf(String placeholder) {
        Matcher matcher = DEFAULT_VALUE.matcher(placeholder);
        assertThat(matcher.matches()).as("placeholder with a default: %s", placeholder).isTrue();
        return matcher.group(1);
    }
}
