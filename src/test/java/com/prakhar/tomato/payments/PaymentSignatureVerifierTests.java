package com.prakhar.tomato.payments;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentSignatureVerifierTests {
    private static final long NOW = 1_700_000_000L;
    private static final byte[] BODY = PaymentTestSupport.bytes(" {\"id\":\"evt_reference\",\"note\":\"é\"}\n");
    private final PaymentSignatureVerifier verifier = new PaymentSignatureVerifier(
            new PaymentWebhookProperties(PaymentTestSupport.SECRET, 300),
            Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC));

    static Stream<Arguments> malformedHeaders() {
        String hex = "0".repeat(64);
        return Stream.of(
                Arguments.of((Object) null),
                Arguments.of(""),
                Arguments.of("t=" + NOW),
                Arguments.of("v1=" + hex),
                Arguments.of("t=" + NOW + ",t=" + NOW),
                Arguments.of("v1=" + hex + ",v1=" + hex),
                Arguments.of("t=abc,v1=" + hex),
                Arguments.of("t=-1,v1=" + hex),
                Arguments.of("t=9999999999999999999,v1=" + hex),
                Arguments.of("t=" + NOW + ",v1=00"),
                Arguments.of("t=" + NOW + ",v1=" + "z".repeat(64)),
                Arguments.of("t=" + NOW + ",v1=" + hex + ",extra=value"),
                Arguments.of("x".repeat(513)));
    }

    @Test
    void acceptsTheIndependentPythonReferenceVector() {
        String signature = "t=1700000000,v1=d7ba05cfa4d05e05173a2958bbae3570efb8e40f2b2c8f446cdae9c50c96596e";
        assertThatCode(() -> verifier.verify(signature, BODY)).doesNotThrowAnyException();
    }

    @Test
    void changingRawBodyWhitespaceInvalidatesTheSignature() {
        String header = PaymentTestSupport.signature(NOW, BODY, PaymentTestSupport.SECRET);
        rejects(header, PaymentTestSupport.bytes("{\"id\":\"evt_reference\",\"note\":\"é\"}"));
    }

    @Test
    void rejectsAnotherSecret() {
        rejects(PaymentTestSupport.signature(NOW, BODY, "another-secret"), BODY);
    }

    @Test
    void timestampIsPartOfTheAuthenticatedMessage() {
        String original = PaymentTestSupport.signature(NOW, BODY, PaymentTestSupport.SECRET);
        rejects(original.replace("t=" + NOW, "t=" + (NOW + 1)), BODY);
    }

    @ParameterizedTest
    @ValueSource(longs = {-301, 301})
    void rejectsCorrectSignaturesOutsideTheTimestampWindow(long offset) {
        rejects(PaymentTestSupport.signature(NOW + offset, BODY, PaymentTestSupport.SECRET), BODY);
    }

    @ParameterizedTest
    @ValueSource(longs = {-300, 0, 300})
    void acceptsTheDocumentedTimestampWindow(long offset) {
        String header = PaymentTestSupport.signature(NOW + offset, BODY, PaymentTestSupport.SECRET);
        assertThatCode(() -> verifier.verify(header, BODY)).doesNotThrowAnyException();
    }

    @Test
    void acceptsUppercaseHexAndHeaderFieldReordering() {
        String header = PaymentTestSupport.signature(NOW, BODY, PaymentTestSupport.SECRET);
        String hex = header.substring(header.indexOf("v1=") + 3).toUpperCase(Locale.ROOT);
        assertThatCode(() -> verifier.verify("v1=" + hex + ", t=" + NOW, BODY)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @MethodSource("malformedHeaders")
    void rejectsMalformedHeaders(String header) {
        rejects(header, BODY);
    }

    @Test
    void oneVerifierCanValidateConcurrentRequests() throws Exception {
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Future<?>> tasks = new ArrayList<>();
            for (int i = 0; i < 32; i++) {
                byte[] body = PaymentTestSupport.bytes("{\"id\":\"evt_" + i + "\"}");
                String header = PaymentTestSupport.signature(NOW, body, PaymentTestSupport.SECRET);
                tasks.add(pool.submit(() -> verifier.verify(header, body)));
            }
            for (Future<?> task : tasks) {
                task.get();
            }
        }
    }

    private void rejects(String header, byte[] body) {
        assertThatThrownBy(() -> verifier.verify(header, body))
                .isInstanceOf(PaymentWebhookException.class)
                .hasMessage("Invalid or expired payment webhook signature");
    }
}
