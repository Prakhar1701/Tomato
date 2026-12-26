package com.prakhar.tomato.payments;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRepository;
import com.prakhar.tomato.orders.OrderRepository;
import com.prakhar.tomato.restaurants.RestaurantService;
import com.prakhar.tomato.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.admin-bootstrap.enabled=false", "spring.datasource.hikari.minimum-idle=0",
        "app.payments.webhook.secret=whsec_aiopen_r2_test"})
@AutoConfigureMockMvc
class PaymentWebhookEndpointTests {
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ActorRepository actors;
    @Autowired
    private RestaurantService restaurants;
    @Autowired
    private OrderRepository orders;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JwtService tokens;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @MockitoSpyBean(name = "paymentWebhookService")
    private PaymentWebhookService payments;

    private PaymentTestSupport.Fixture fixture;

    static Stream<String> missingFieldBodies() {
        return Stream.of(
                "{}",
                "{\"id\":\"evt\",\"type\":\"payment.succeeded\"}",
                "{\"id\":\"evt\",\"type\":\"payment.succeeded\",\"data\":{}}",
                "{\"id\":\"evt\",\"type\":\"payment.succeeded\",\"data\":{\"amount\":250}}",
                "{\"id\":\"evt\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"00000000-0000-0000-0000-000000000001\"}}");
    }

    @BeforeEach
    void committedFixtures() {
        fixture = new TransactionTemplate(transactionManager).execute(status ->
                PaymentTestSupport.create(actors, restaurants, orders));
    }

    @AfterEach
    void cleanup() {
        if (fixture != null) {
            new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                    PaymentTestSupport.delete(jdbc, fixture));
        }
    }

    @Test
    void exactEvaluatorPayloadWithoutJwtRecordsPaymentButLeavesStatusPlaced() throws Exception {
        Timestamp statusTime = jdbc.queryForObject("SELECT status_changed_at FROM orders WHERE id = ?",
                Timestamp.class, fixture.firstOrder());
        signed(body("evt_success", "250.00"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.received").value(true));

        assertThat(paidAt(fixture.firstOrder())).isNotNull();
        assertThat(receiptCount()).isEqualTo(1);
        assertThat(storedStatus()).isEqualTo("PLACED");
        assertThat(jdbc.queryForObject("SELECT status_changed_at FROM orders WHERE id = ?",
                Timestamp.class, fixture.firstOrder())).isEqualTo(statusTime);
    }

    @Test
    void paymentUnlocksRestaurantAcceptanceAndReady() throws Exception {
        update(fixture.restaurant(), "ACCEPTED")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("PAYMENT_REQUIRED"));
        signed(body("evt_unlock", "250.00")).andExpect(status().isOk());
        update(fixture.restaurant(), "ACCEPTED")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        update(fixture.restaurant(), "READY")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM dispatch_jobs WHERE order_id = ?",
                Long.class, fixture.firstOrder())).isEqualTo(1);
    }

    @Test
    void missingSignatureIsUnauthorized() throws Exception {
        postWebhook(body("evt_missing_signature", "250.00"), null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_WEBHOOK_SIGNATURE"));
        assertUnpaidWithoutReceipt();
    }

    @Test
    void jwtDoesNotReplaceProviderSignature() throws Exception {
        mvc.perform(post("/api/payments/webhook")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issueToken(fixture.customer()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PaymentTestSupport.bytes(body("evt_jwt_only", "250.00"))))
                .andExpect(status().isUnauthorized());
        assertUnpaidWithoutReceipt();
    }

    @Test
    void wrongSigningSecretIsRejected() throws Exception {
        String body = body("evt_wrong_secret", "250.00");
        postWebhook(body, PaymentTestSupport.signature(Instant.now().getEpochSecond(),
                PaymentTestSupport.bytes(body), "wrong-secret"))
                .andExpect(status().isUnauthorized());
        assertUnpaidWithoutReceipt();
    }

    @Test
    void changingRawBodyAfterSigningIsRejected() throws Exception {
        String body = body("evt_changed_body", "250.00");
        postWebhook(body + " ", PaymentTestSupport.header(body))
                .andExpect(status().isUnauthorized());
        assertUnpaidWithoutReceipt();
    }

    @Test
    void signatureIsCheckedBeforeJsonDecoding() throws Exception {
        postWebhook("{", "t=123,v1=" + "0".repeat(64))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_WEBHOOK_SIGNATURE"));
    }

    @ParameterizedTest
    @ValueSource(longs = {-600, 600})
    void expiredOrFarFutureSignaturesAreRejected(long offset) throws Exception {
        String body = body("evt_outside_window", "250.00");
        postWebhook(body, PaymentTestSupport.signature(Instant.now().getEpochSecond() + offset,
                PaymentTestSupport.bytes(body), PaymentTestSupport.SECRET))
                .andExpect(status().isUnauthorized());
        assertUnpaidWithoutReceipt();
    }

    @Test
    void repeatedEventIdIsRejectedEvenWithAFreshValidSignature() throws Exception {
        String body = body("evt_replay", "250.00");
        signed(body).andExpect(status().isOk());
        Timestamp firstPaidAt = paidAt(fixture.firstOrder());
        postWebhook(body, PaymentTestSupport.signature(Instant.now().getEpochSecond() + 1,
                PaymentTestSupport.bytes(body), PaymentTestSupport.SECRET))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PAYMENT_EVENT_REPLAY"));

        assertThat(paidAt(fixture.firstOrder())).isEqualTo(firstPaidAt);
        assertThat(receiptCount()).isEqualTo(1);
    }

    @Test
    void distinctEventIdDoesNotReapplyAnAlreadyRecordedOrderPayment() throws Exception {
        signed(body("evt_first", "250.00")).andExpect(status().isOk());
        Timestamp firstPaidAt = paidAt(fixture.firstOrder());
        signed(body("evt_second", "250.00")).andExpect(status().isOk());
        assertThat(paidAt(fixture.firstOrder())).isEqualTo(firstPaidAt);
        assertThat(receiptCount()).isEqualTo(2);
        assertThat(storedStatus()).isEqualTo("PLACED");
    }

    @Test
    void rejectedAmountDoesNotConsumeTheEventId() throws Exception {
        signed(body("evt_retry_amount", "249.00"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PAYMENT_AMOUNT_MISMATCH"));
        assertUnpaidWithoutReceipt();
        signed(body("evt_retry_amount", "250.00")).andExpect(status().isOk());
        assertThat(paidAt(fixture.firstOrder())).isNotNull();
        assertThat(receiptCount()).isEqualTo(1);
    }

    @Test
    void missingOrderDoesNotConsumeTheEventId() throws Exception {
        signed(PaymentTestSupport.body("evt_retry_order", UUID.randomUUID(), "250.00"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        assertThat(receiptCount()).isZero();
        signed(body("evt_retry_order", "250.00")).andExpect(status().isOk());
    }

    @Test
    void reusedIdCannotPayAnotherOrder() throws Exception {
        signed(body("evt_bound", "250.00")).andExpect(status().isOk());
        signed(PaymentTestSupport.body("evt_bound", fixture.secondOrder(), "250.00"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("PAYMENT_EVENT_REPLAY"));
        assertThat(paidAt(fixture.secondOrder())).isNull();
        assertThat(receiptCount()).isEqualTo(1);
    }

    @Test
    void equivalentDecimalAmountMatchesTheStoredTotal() throws Exception {
        signed(body("evt_decimal", "250")).andExpect(status().isOk());
        assertThat(paidAt(fixture.firstOrder())).isNotNull();
    }

    @Test
    void correctlySignedWhitespaceAndUtf8ArePreserved() throws Exception {
        String body = " { \"id\":\"evt_é\", \"type\":\"payment.succeeded\", \"data\": {"
                + "\"order_id\":\"" + fixture.firstOrder() + "\",\"amount\":250.00} }\n";
        signed(body).andExpect(status().isOk());
        assertThat(paidAt(fixture.firstOrder())).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "null", "[]", "{} {}"})
    void correctlySignedMalformedBodiesAreBadRequest(String body) throws Exception {
        signed(body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"));
        assertUnpaidWithoutReceipt();
    }

    @ParameterizedTest
    @MethodSource("missingFieldBodies")
    void missingRequiredFieldsAreValidationErrors(String body) throws Exception {
        signed(body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fields").isNotEmpty());
        assertUnpaidWithoutReceipt();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.001", "10000000000.00"})
    void invalidAmountsAreRejected(String amount) throws Exception {
        signed(body("evt_bad_amount", amount)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        assertUnpaidWithoutReceipt();
    }

    @Test
    void unsupportedEventTypeIsRejected() throws Exception {
        signed(body("evt_other_type", "250.00").replace("payment.succeeded", "payment.failed"))
                .andExpect(status().isBadRequest());
        assertUnpaidWithoutReceipt();
    }

    @Test
    void validLatePaymentNeverReopensACancelledOrder() throws Exception {
        update(fixture.customer(), "CANCELLED").andExpect(status().isOk());
        signed(body("evt_late_payment", "250.00")).andExpect(status().isOk());
        assertThat(paidAt(fixture.firstOrder())).isNotNull();
        assertThat(storedStatus()).isEqualTo("CANCELLED");
        update(fixture.restaurant(), "ACCEPTED").andExpect(status().isConflict());
    }

    @Test
    void failureAfterReceiptInsertionRollsBackPaymentAndEventTogether() throws Exception {
        PaymentWebhookService target = AopTestUtils.getUltimateTargetObject(payments);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("simulated failure after payment receipt insertion");
        }).when(target).process(org.mockito.ArgumentMatchers.any());

        signed(body("evt_atomic", "250.00"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"));

        assertUnpaidWithoutReceipt();
    }

    @Test
    void onlyTheWebhookPostIsPublic() throws Exception {
        mvc.perform(get("/api/payments/webhook")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/orders/{id}", fixture.firstOrder())).andExpect(status().isUnauthorized());
    }

    @Test
    void openApiDocumentsTheExactJsonAndSignatureHeaderWithoutJwt() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/payments/webhook'].post.security").isEmpty())
                .andExpect(jsonPath("$.paths['/api/payments/webhook'].post.requestBody.content['application/json'].schema['$ref']")
                        .value("#/components/schemas/PaymentWebhookRequest"))
                .andExpect(jsonPath("$.paths['/api/payments/webhook'].post.parameters[?(@.name == 'X-Signature')].required")
                        .value(hasItem(true)))
                .andExpect(jsonPath("$.components.schemas.PaymentWebhookRequest.properties.id").exists());
    }

    private String body(String eventId, String amount) {
        return PaymentTestSupport.body(eventId, fixture.firstOrder(), amount);
    }

    private ResultActions signed(String body) throws Exception {
        return postWebhook(body, PaymentTestSupport.header(body));
    }

    private ResultActions postWebhook(String body, String signature) throws Exception {
        var request = post("/api/payments/webhook").contentType(MediaType.APPLICATION_JSON)
                .content(PaymentTestSupport.bytes(body));
        if (signature != null) {
            request.header("X-Signature", signature);
        }
        return mvc.perform(request);
    }

    private ResultActions update(Actor actor, String target) throws Exception {
        return mvc.perform(post("/api/orders/{id}/status", fixture.firstOrder())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issueToken(actor))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + target + "\"}"));
    }

    private Timestamp paidAt(UUID id) {
        return jdbc.queryForObject("SELECT paid_at FROM orders WHERE id = ?", Timestamp.class, id);
    }

    private String storedStatus() {
        return jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, fixture.firstOrder());
    }

    private long receiptCount() {
        return jdbc.queryForObject("SELECT count(*) FROM payment_events WHERE order_id IN (?, ?)",
                Long.class, fixture.firstOrder(), fixture.secondOrder());
    }

    private void assertUnpaidWithoutReceipt() {
        assertThat(paidAt(fixture.firstOrder())).isNull();
        assertThat(receiptCount()).isZero();
    }
}
