package com.prakhar.tomato.support;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;

@ConfigurationProperties(prefix = "app.support.ai")
public record SupportAiProperties(String apiKey, String model, URI endpoint, Duration timeout) {
    public SupportAiProperties {
        apiKey = apiKey == null ? "" : apiKey.strip();
        if (model == null || model.isBlank()) throw new IllegalArgumentException("Support AI model is required");
        if (endpoint == null || endpoint.getHost() == null
                || !("https".equals(endpoint.getScheme()) || "http".equals(endpoint.getScheme()))) {
            throw new IllegalArgumentException("Support AI endpoint must be an HTTP or HTTPS URL");
        }
        if (timeout == null || timeout.compareTo(Duration.ofSeconds(1)) < 0
                || timeout.compareTo(Duration.ofSeconds(30)) > 0) {
            throw new IllegalArgumentException("Support AI timeout must be between 1 and 30 seconds");
        }
    }

    @Override
    public String toString() {
        return "SupportAiProperties[apiKey=[redacted], model=" + model + ", endpoint=" + endpoint
                + ", timeout=" + timeout + "]";
    }
}
