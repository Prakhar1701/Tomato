package com.prakhar.tomato.payments;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;

@Component
public class PaymentSignatureVerifier {
    private final SecretKey key;
    private final long toleranceSeconds;
    private final Clock clock;

    public PaymentSignatureVerifier(PaymentWebhookProperties properties,
                                    @Qualifier("paymentWebhookClock") Clock clock) {
        this.key = new SecretKeySpec(properties.secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.toleranceSeconds = properties.toleranceSeconds();
        this.clock = clock;
    }

    public void verify(String header, byte[] rawBody) {
        if (header == null || header.length() > 512) {
            throw PaymentWebhookException.invalidSignature();
        }

        String[] parts = header.split(",", -1);
        String timestampText = null;
        String signatureText = null;
        if (parts.length != 2) {
            throw PaymentWebhookException.invalidSignature();
        }
        for (String rawPart : parts) {
            String part = rawPart.strip();
            if (part.startsWith("t=") && timestampText == null) {
                timestampText = part.substring(2);
            } else if (part.startsWith("v1=") && signatureText == null) {
                signatureText = part.substring(3);
            } else {
                throw PaymentWebhookException.invalidSignature();
            }
        }

        if (timestampText == null || !timestampText.matches("[0-9]{1,19}")
                || signatureText == null || !signatureText.matches("[0-9a-fA-F]{64}")) {
            throw PaymentWebhookException.invalidSignature();
        }

        long timestamp;
        try {
            timestamp = Long.parseLong(timestampText);
        } catch (NumberFormatException exception) {
            throw PaymentWebhookException.invalidSignature();
        }
        long now = clock.instant().getEpochSecond();
        if (timestamp < now - toleranceSeconds || timestamp > now + toleranceSeconds) {
            throw PaymentWebhookException.invalidSignature();
        }

        try {
            // Mac is stateful: each verification uses its own instance.
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update((timestampText + ".").getBytes(StandardCharsets.UTF_8));
            byte[] expected = mac.doFinal(rawBody);
            byte[] supplied = HexFormat.of().parseHex(signatureText);
            if (!MessageDigest.isEqual(expected, supplied)) {
                throw PaymentWebhookException.invalidSignature();
            }
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Payment signature verification is unavailable", exception);
        }
    }
}
