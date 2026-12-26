package com.prakhar.tomato.orders;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRepository;
import com.prakhar.tomato.actor.ActorRole;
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
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = "app.admin-bootstrap.enabled=false")
@AutoConfigureMockMvc
class OrderCreationConcurrencyTests {
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ActorRepository actors;
    @Autowired
    private RestaurantService restaurants;
    @Autowired
    private JwtService tokens;
    @Autowired
    private JsonMapper json;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private Fixture fixture;

    @BeforeEach
    void committedFixtures() {
        fixture = new TransactionTemplate(transactionManager).execute(status -> {
            Actor customer = actors.saveAndFlush(new Actor(ActorRole.CUSTOMER));
            Actor restaurant = actors.saveAndFlush(new Actor(ActorRole.RESTAURANT));
            restaurants.createProfile(restaurant, 28.6139, 77.2090);
            return new Fixture(customer.getId(), restaurant.getId(), tokens.issueToken(customer));
        });
    }

    @AfterEach
    void cleanOnlyThisTestsCommittedData() {
        if (fixture == null) {
            return;
        }
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update("DELETE FROM orders WHERE customer_id = ?", fixture.customerId());
            jdbc.update("DELETE FROM restaurant_profiles WHERE actor_id = ?", fixture.restaurantId());
            jdbc.update("DELETE FROM actors WHERE id IN (?, ?)", fixture.customerId(), fixture.restaurantId());
        });
    }

    @Test
    void parallelIdenticalRequestsCreateOneCommittedOrder() throws Exception {
        List<Reply> replies = race("parallel-identical",
                java.util.Collections.nCopies(8, request("250.00")));

        assertThat(replies).allSatisfy(reply -> assertThat(reply.status()).isEqualTo(201));
        assertThat(replies.stream().map(Reply::body).distinct().toList()).hasSize(1);
        assertThat(orderCount("parallel-identical")).isEqualTo(1);
    }

    @Test
    void parallelDifferentPayloadsHaveOneWinnerAndConflictsForTheOtherPayload() throws Exception {
        List<String> bodies = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            bodies.add(request(i % 2 == 0 ? "250.00" : "251.00"));
        }

        List<Reply> replies = race("parallel-conflict", bodies);

        assertThat(replies.stream().filter(reply -> reply.status() == 201).toList()).hasSize(4);
        assertThat(replies.stream().filter(reply -> reply.status() == 409).toList()).hasSize(4);
        assertThat(replies.stream().filter(reply -> reply.status() == 201).map(Reply::body).distinct().toList())
                .hasSize(1);
        for (Reply reply : replies) {
            if (reply.status() == 409) {
                assertThat(json.readTree(reply.body()).get("error").get("code").asText())
                        .isEqualTo("IDEMPOTENCY_CONFLICT");
            }
        }
        assertThat(orderCount("parallel-conflict")).isEqualTo(1);
    }

    private List<Reply> race(String key, List<String> bodies) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(bodies.size());
        CountDownLatch ready = new CountDownLatch(bodies.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Reply>> futures = new ArrayList<>();
        try {
            for (String body : bodies) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Race start timed out");
                    }
                    var response = mvc.perform(post("/api/orders")
                                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + fixture.token())
                                    .header("Idempotency-Key", key)
                                    .contentType(MediaType.APPLICATION_JSON).content(body))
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

    private long orderCount(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM orders WHERE customer_id = ? AND idempotency_key = ?",
                Long.class, fixture.customerId(), key);
    }

    private String request(String total) {
        return """
                {"restaurant_id":"%s", "total":%s, "delivery":{"lat":28.6200,"lng":77.2100}}
                """.formatted(fixture.restaurantId(), total);
    }

    private record Fixture(UUID customerId, UUID restaurantId, String token) {
    }

    private record Reply(int status, String body) {
    }
}
