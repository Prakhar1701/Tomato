package com.prakhar.tomato.dispatch;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRepository;
import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.orders.OrderRepository;
import com.prakhar.tomato.restaurants.RestaurantService;
import com.prakhar.tomato.riders.RiderService;
import com.prakhar.tomato.riders.location.RedisRiderLocationStore;
import com.prakhar.tomato.riders.location.RiderLocationProperties;
import com.prakhar.tomato.riders.location.dto.RiderLocationRequest;
import com.prakhar.tomato.security.JwtService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Polling consumes any due row. Give these tests their own queue, even on a shared dev database.
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
abstract class DispatchTestSupport {
    @Autowired
    JdbcTemplate db;
    @Autowired
    MockMvc mvc;
    @Autowired
    JwtService tokens;
    @Autowired
    ActorRepository actors;
    @Autowired
    RestaurantService restaurants;
    @Autowired
    RiderService riders;
    @Autowired
    OrderRepository orders;
    @Autowired
    DispatchQueue queue;
    @Autowired
    DispatchWorker worker;
    @Autowired
    DispatchMatcher matcher;
    @Autowired
    OfferRepository offers;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    RedisRiderLocationStore locations;
    @Autowired
    RiderLocationProperties keys;
    @Autowired
    StringRedisTemplate redis;
    Actor customer, restaurant, near, far;
    @Value("${spring.flyway.default-schema}")
    private String schema;

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry registry) {
        String schema = "dispatch_test_" + UUID.randomUUID().toString().replace("-", "");
        registry.add("spring.datasource.hikari.schema", () -> schema);
        registry.add("spring.flyway.schemas", () -> schema);
        registry.add("spring.flyway.default-schema", () -> schema);
        registry.add("app.rider-locations.key-prefix", () -> "tomato:test:" + schema);
    }

    @BeforeEach
    void arrange() {
        assertThat(db.queryForObject("SELECT current_schema()", String.class)).isEqualTo(schema);
        assertThat(keys.keyPrefix()).isEqualTo("tomato:test:" + schema);
        tx.executeWithoutResult(s -> {
            customer = actors.saveAndFlush(new Actor(ActorRole.CUSTOMER));
            restaurant = actors.saveAndFlush(new Actor(ActorRole.RESTAURANT));
            restaurants.createProfile(restaurant, 28.6139, 77.2090);
            near = newRider(1);
            far = newRider(1);
        });
    }

    Actor newRider(int capacity) {
        Actor rider = actors.saveAndFlush(new Actor(ActorRole.RIDER));
        riders.createProfile(rider, capacity, 28.6139, 77.2090);
        return rider;
    }

    @AfterEach
    void cleanFixtures() {
        if (!schema.matches("dispatch_test_[0-9a-f]{32}") || !schema.equals(db.queryForObject("SELECT current_schema()", String.class)))
            return;
        if (keys.keyPrefix().equals("tomato:test:" + schema)) {
            redis.delete(List.of(keys.geoKey(), keys.lastSeenKey(), keys.positionsKey()));
        }
        // Only the randomly named test schema is reachable on these connections.
        db.execute("TRUNCATE TABLE " + schema + ".actors CASCADE");
    }

    @AfterAll
    void removeTestSchema() {
        if (schema.matches("dispatch_test_[0-9a-f]{32}")) {
            db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    void ping(Actor rider, double latitude) {
        locations.upsert(rider.getId(), new RiderLocationRequest(
                BigDecimal.valueOf(latitude), BigDecimal.valueOf(77.2090), null));
    }

    UUID paidOrder() {
        UUID id = UUID.randomUUID();
        tx.executeWithoutResult(s -> {
            orders.insertIfAbsent(id, customer.getId(), restaurant.getId(), new BigDecimal("250.00"),
                    28.6200, 77.2100, id.toString(), "a".repeat(64));
            db.update("UPDATE orders SET status='ACCEPTED', paid_at=clock_timestamp() WHERE id=?", id);
        });
        return id;
    }

    UUID ready() throws Exception {
        UUID id = paidOrder();
        change(restaurant, id, "READY").andExpect(status().isOk());
        return id;
    }

    ResultActions change(Actor actor, UUID order, String target) throws Exception {
        return mvc.perform(post("/api/orders/{id}/status", order)
                .header("Authorization", bearer(actor)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"" + target + "\"}"));
    }

    String bearer(Actor actor) {
        return "Bearer " + tokens.issueToken(actor);
    }

    ResultActions list(Actor actor) throws Exception {
        return mvc.perform(get("/api/riders/{id}/offers", actor.getId()).header("Authorization", bearer(actor)));
    }

    ResultActions accept(Actor actor, UUID offer) throws Exception {
        return mvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", actor.getId(), offer)
                .header("Authorization", bearer(actor)));
    }

    UUID offer(Actor rider) {
        var open = offers.list(rider.getId());
        assertThat(open).hasSize(1);
        return open.getFirst().offerId();
    }

    void due(UUID order) {
        db.update("UPDATE dispatch_jobs SET next_attempt_at=clock_timestamp() WHERE order_id=?", order);
    }

    void expire(UUID order) {
        db.update("""
                UPDATE rider_offers SET offered_at=clock_timestamp()-INTERVAL '31 seconds',
                                        expires_at=clock_timestamp()-INTERVAL '1 second'
                WHERE order_id=? AND state='PENDING'
                """, order);
        due(order);
    }

    int count(String predicate, Object... args) {
        return db.queryForObject("SELECT count(*) FROM " + predicate, Integer.class, args);
    }

    <T> List<T> race(List<Callable<T>> actions) throws Exception {
        var start = new CyclicBarrier(actions.size());
        try (var pool = Executors.newFixedThreadPool(actions.size())) {
            var futures = new ArrayList<Future<T>>();
            for (var action : actions) {
                futures.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return action.call();
                }));
            }
            var results = new ArrayList<T>();
            for (var future : futures) results.add(future.get(20, TimeUnit.SECONDS));
            return results;
        }
    }
}
