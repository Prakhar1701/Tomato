package com.prakhar.tomato.payments;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRepository;
import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.orders.OrderRepository;
import com.prakhar.tomato.restaurants.RestaurantService;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

final class PaymentTestSupport {
    static final String SECRET = "whsec_aiopen_r2_test";

    private PaymentTestSupport() {
    }

    static Fixture create(ActorRepository actors, RestaurantService restaurants, OrderRepository orders) {
        Actor customer = actors.saveAndFlush(new Actor(ActorRole.CUSTOMER));
        Actor restaurant = actors.saveAndFlush(new Actor(ActorRole.RESTAURANT));
        restaurants.createProfile(restaurant, 28.6139, 77.2090);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        orders.insertIfAbsent(first, customer.getId(), restaurant.getId(), new BigDecimal("250.00"),
                28.6200, 77.2100, "payment-first", "a".repeat(64));
        orders.insertIfAbsent(second, customer.getId(), restaurant.getId(), new BigDecimal("250.00"),
                28.6200, 77.2100, "payment-second", "b".repeat(64));
        return new Fixture(first, second, customer, restaurant);
    }

    static void delete(JdbcTemplate jdbc, Fixture fixture) {
        jdbc.update("DELETE FROM dispatch_jobs WHERE order_id IN (?, ?)", fixture.firstOrder(), fixture.secondOrder());
        jdbc.update("DELETE FROM payment_events WHERE order_id IN (?, ?)", fixture.firstOrder(), fixture.secondOrder());
        jdbc.update("DELETE FROM orders WHERE id IN (?, ?)", fixture.firstOrder(), fixture.secondOrder());
        jdbc.update("DELETE FROM restaurant_profiles WHERE actor_id = ?", fixture.restaurant().getId());
        jdbc.update("DELETE FROM actors WHERE id IN (?, ?)", fixture.customer().getId(), fixture.restaurant().getId());
    }

    static String body(String eventId, UUID orderId, String amount) {
        return """
                {"id":"%s","type":"payment.succeeded","data":{"order_id":"%s","amount":%s}}
                """.formatted(eventId, orderId, amount).strip();
    }

    static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static String header(String body) {
        return signature(Instant.now().getEpochSecond(), bytes(body), SECRET);
    }

    static String signature(long timestamp, byte[] body, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(bytes(secret), "HmacSHA256"));
            mac.update(bytes(timestamp + "."));
            return "t=" + timestamp + ",v1=" + HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    record Fixture(UUID firstOrder, UUID secondOrder, Actor customer, Actor restaurant) {
    }
}
