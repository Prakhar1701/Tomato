package com.prakhar.tomato.payments;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.payments.webhook")
public record PaymentWebhookProperties(String secret, long toleranceSeconds) {
    public PaymentWebhookProperties {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("Payment webhook secret is required");
        }
        if (toleranceSeconds < 1 || toleranceSeconds > 3600) {
            throw new IllegalArgumentException("Webhook tolerance must be between 1 and 3600 seconds");
        }
    }

    @Override
    public String toString() {
        return "PaymentWebhookProperties[secret=[redacted], toleranceSeconds=" + toleranceSeconds + "]";
    }
}
