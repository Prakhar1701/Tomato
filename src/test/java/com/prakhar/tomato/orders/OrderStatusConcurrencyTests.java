package com.prakhar.tomato.orders;

import com.prakhar.tomato.actor.ActorRepository;
import com.prakhar.tomato.restaurants.RestaurantService;
import com.prakhar.tomato.riders.RiderService;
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
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = "app.admin-bootstrap.enabled=false")
@AutoConfigureMockMvc
class OrderStatusConcurrencyTests {
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ActorRepository actors;
    @Autowired
    private RestaurantService restaurants;
    @Autowired
    private RiderService riders;
    @Autowired
    private OrderRepository orders;
    @Autowired
    private JwtService tokens;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private OrderStatusFixtures.Fixture fixture;

    @BeforeEach
    void committedFixtures() {
        fixture = new TransactionTemplate(transactionManager).execute(status ->
                OrderStatusFixtures.create(actors, restaurants, riders, orders));
        OrderStatusFixtures.seed(jdbc, fixture, OrderStatus.ACCEPTED, true, false);
    }

    @AfterEach
    void cleanup() {
        if (fixture != null) {
            new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                    OrderStatusFixtures.delete(jdbc, fixture));
        }
    }

    @Test
    void parallelReadyRequestsCreateExactlyOneCommittedJob() throws Exception {
        String token = tokens.issueToken(fixture.restaurant());
        List<Attempt> attempts = Collections.nCopies(8, new Attempt(token, OrderStatus.READY));

        List<Reply> replies = race(attempts);

        assertThat(replies).allSatisfy(reply -> assertThat(reply.status()).isEqualTo(200));
        assertThat(replies.stream().map(Reply::body).distinct().toList()).hasSize(1);
        assertThat(storedStatus()).isEqualTo("READY");
        assertThat(jobCount()).isEqualTo(1);
    }

    @Test
    void customerCancellationAndReadyCannotBothWinFromAccepted() throws Exception {
        List<Reply> replies = race(List.of(
                new Attempt(tokens.issueToken(fixture.customer()), OrderStatus.CANCELLED),
                new Attempt(tokens.issueToken(fixture.restaurant()), OrderStatus.READY)));

        assertThat(replies.stream().map(Reply::status).toList()).containsExactlyInAnyOrder(200, 409);
        String finalStatus = storedStatus();
        assertThat(finalStatus).isIn("READY", "CANCELLED");
        assertThat(jobCount()).isEqualTo(finalStatus.equals("READY") ? 1 : 0);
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
                    var response = mvc.perform(post("/api/orders/{id}/status", fixture.orderId())
                                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + attempt.token())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"status\":\"" + attempt.target().name() + "\"}"))
                            .andReturn().getResponse();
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

    private String storedStatus() {
        return jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, fixture.orderId());
    }

    private long jobCount() {
        return jdbc.queryForObject("SELECT count(*) FROM dispatch_jobs WHERE order_id = ?",
                Long.class, fixture.orderId());
    }

    private record Attempt(String token, OrderStatus target) {
    }

    private record Reply(int status, String body) {
    }
}
