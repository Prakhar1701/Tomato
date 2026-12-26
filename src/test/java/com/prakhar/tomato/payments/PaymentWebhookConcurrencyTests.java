package com.prakhar.tomato.payments;

import com.prakhar.tomato.actor.ActorRepository;
import com.prakhar.tomato.orders.OrderRepository;
import com.prakhar.tomato.restaurants.RestaurantService;
import com.prakhar.tomato.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {"app.admin-bootstrap.enabled=false", "spring.datasource.hikari.minimum-idle=0",
        "app.payments.webhook.secret=whsec_aiopen_r2_test"})
@AutoConfigureMockMvc
class PaymentWebhookConcurrencyTests {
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

    private PaymentTestSupport.Fixture fixture;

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
    void simultaneousCopiesHaveOneSuccessAndRejectTheRemainingReplays() throws Exception {
        Attempt attempt = webhook("evt_parallel_same", fixture.firstOrder());
        List<Reply> replies = race(Collections.nCopies(8, attempt));

        assertThat(replies.stream().filter(reply -> reply.status() == 200).toList()).hasSize(1);
        assertThat(replies.stream().filter(reply -> reply.status() == 409).toList()).hasSize(7);
        assertThat(receiptCount()).isEqualTo(1);
        assertThat(paidOrderCount()).isEqualTo(1);
    }

    @Test
    void oneEventIdCannotPayTwoOrdersDuringARace() throws Exception {
        List<Attempt> attempts = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            attempts.add(webhook("evt_two_orders", i % 2 == 0 ? fixture.firstOrder() : fixture.secondOrder()));
        }
        List<Reply> replies = race(attempts);

        assertThat(replies.stream().filter(reply -> reply.status() == 200).toList()).hasSize(1);
        assertThat(replies.stream().filter(reply -> reply.status() == 409).toList()).hasSize(7);
        assertThat(receiptCount()).isEqualTo(1);
        assertThat(paidOrderCount()).isEqualTo(1);
        UUID paid = jdbc.queryForObject("SELECT id FROM orders WHERE id IN (?, ?) AND paid_at IS NOT NULL",
                UUID.class, fixture.firstOrder(), fixture.secondOrder());
        assertThat(jdbc.queryForObject("SELECT order_id FROM payment_events WHERE event_id = ?",
                UUID.class, "evt_two_orders")).isEqualTo(paid);
    }

    @Test
    void distinctEventsForOneOrderAreRecordedWithoutDuplicatingItsPaymentState() throws Exception {
        List<Attempt> attempts = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            attempts.add(webhook("evt_distinct_" + i, fixture.firstOrder()));
        }
        List<Reply> replies = race(attempts);

        assertThat(replies).allSatisfy(reply -> assertThat(reply.status()).isEqualTo(200));
        assertThat(receiptCount()).isEqualTo(8);
        assertThat(paidOrderCount()).isEqualTo(1);
    }

    @Test
    void paymentRacingWithCancellationNeverReopensTheOrder() throws Exception {
        Attempt cancel = new Attempt("/api/orders/" + fixture.firstOrder() + "/status",
                "{\"status\":\"CANCELLED\"}", null, tokens.issueToken(fixture.customer()));
        List<Reply> replies = race(List.of(webhook("evt_cancel_race", fixture.firstOrder()), cancel));

        assertThat(replies).allSatisfy(reply -> assertThat(reply.status()).isEqualTo(200));
        assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id = ?",
                String.class, fixture.firstOrder())).isEqualTo("CANCELLED");
        assertThat(receiptCount()).isEqualTo(1);
        assertThat(paidOrderCount()).isEqualTo(1);
    }

    private Attempt webhook(String eventId, UUID orderId) {
        String body = PaymentTestSupport.body(eventId, orderId, "250.00");
        return new Attempt("/api/payments/webhook", body, PaymentTestSupport.header(body), null);
    }

    private List<Reply> race(List<Attempt> attempts) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(attempts.size());
        CountDownLatch ready = new CountDownLatch(attempts.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Reply>> futures = new ArrayList<>();
        try {
            for (Attempt attempt : attempts) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Race start timed out");
                    }
                    var request = post(attempt.path()).contentType(MediaType.APPLICATION_JSON)
                            .content(PaymentTestSupport.bytes(attempt.body()));
                    if (attempt.signature() != null) {
                        request.header("X-Signature", attempt.signature());
                    }
                    if (attempt.jwt() != null) {
                        request.header(HttpHeaders.AUTHORIZATION, "Bearer " + attempt.jwt());
                    }
                    var response = mvc.perform(request).andReturn().getResponse();
                    return new Reply(response.getStatus(), response.getContentAsString());
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Reply> replies = new ArrayList<>();
            for (Future<Reply> future : futures) {
                replies.add(future.get(30, TimeUnit.SECONDS));
            }
            return replies;
        } finally {
            start.countDown();
            pool.shutdownNow();
            if (!pool.awaitTermination(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Race requests did not finish");
            }
        }
    }

    private long receiptCount() {
        return jdbc.queryForObject("SELECT count(*) FROM payment_events WHERE order_id IN (?, ?)",
                Long.class, fixture.firstOrder(), fixture.secondOrder());
    }

    private long paidOrderCount() {
        return jdbc.queryForObject("SELECT count(*) FROM orders WHERE id IN (?, ?) AND paid_at IS NOT NULL",
                Long.class, fixture.firstOrder(), fixture.secondOrder());
    }

    private record Attempt(String path, String body, String signature, String jwt) {
    }

    private record Reply(int status, String body) {
    }
}
