package com.prakhar.tomato.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(
        String issuer,
        String audience,
        long ttlSeconds,
        String secretBase64
) {
    public JwtProperties {
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalArgumentException("JWT issuer is required");
        }

        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("JWT audience is required");
        }

        if (ttlSeconds <= 0) {
            throw new IllegalArgumentException("JWT lifetime must be positive");
        }

        if (secretBase64 == null || secretBase64.isBlank()) {
            throw new IllegalArgumentException("JWT signing secret is required");
        }
    }
}
