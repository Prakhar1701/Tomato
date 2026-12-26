package com.prakhar.tomato.dispatch;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.security.JwtProperties;
import com.prakhar.tomato.security.JwtService;
import com.prakhar.tomato.tracking.TrackingEvent;
import com.prakhar.tomato.tracking.TrackingEvent.LocationStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static com.prakhar.tomato.orders.OrderStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Reuse committed dispatch fixtures and real Redis. Read SSE over a real HTTP connection.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.dispatch.worker-enabled=false", "app.tracking.refresh-ms=100"})
@AutoConfigureMockMvc
class OrderTrackingTests extends DispatchTestSupport {
    @Value("${local.server.port}")
    int port;
    @Autowired
    JsonMapper json;
    @Autowired
    JwtProperties jwtProperties;
    @Autowired
    JwtEncoder encoder;

    @Test
    void oneConnectionFollowsTheOrderFromUnassignedThroughMovementToDelivery() throws Exception {
        UUID order = paidOrder();
        try (var stream = connect(order)) {
            var initial = stream.next();
            assertThat(initial.id()).isEqualTo(order);
            assertThat(initial.status()).isEqualTo(ACCEPTED);
            assertThat(initial.total()).isEqualByComparingTo("250.00");
            assertThat(initial.locationStatus()).isEqualTo(LocationStatus.UNASSIGNED);
            assertThat(initial.location()).isNull();
            assertThat(initial.etaSeconds()).isNull();

            sendPing(near, 28.614);
            change(restaurant, order, "READY").andExpect(status().isOk());
            worker.runOnce();
            var ready = stream.next();
            assertThat(ready.status()).isEqualTo(READY);
            assertThat(ready.riderId()).isNull();
            assertThat(ready.location()).isNull();

            accept(near, offer(near)).andExpect(status().isOk());
            var assigned = stream.next();
            assertThat(assigned.riderId()).isEqualTo(near.getId());
            assertThat(assigned.locationStatus()).isEqualTo(LocationStatus.ONLINE);
            assertThat(assigned.location().lat()).isEqualByComparingTo("28.614");
            assertThat(assigned.etaSeconds()).isPositive();

            change(near, order, "PICKED_UP").andExpect(status().isOk());
            var pickedUp = stream.next();
            assertThat(pickedUp.status()).isEqualTo(PICKED_UP);
            assertThat(pickedUp.etaSeconds()).isLessThan(assigned.etaSeconds());
            sendPing(far, 28.627);
            sendPing(near, 28.619);
            var moved = stream.next();
            assertThat(moved.location().lat()).isEqualByComparingTo("28.619");
            assertThat(moved.etaSeconds()).isPositive().isLessThan(pickedUp.etaSeconds());

            change(near, order, "DELIVERED").andExpect(status().isOk());
            var last = stream.next();
            assertThat(last.status()).isEqualTo(DELIVERED);
            assertThat(last.location()).isNull();
            assertThat(last.etaSeconds()).isZero();
            assertThat(stream.next()).isNull();
        }
    }

    @Test
    void cancellationStopsBothSubscribersAndReconnectOnlyReturnsFinalState() throws Exception {
        UUID order = assignedOrder();
        try (var first = connect(order); var second = connect(order)) {
            assertThat(first.next()).isEqualTo(second.next());
            change(restaurant, order, "CANCELLED").andExpect(status().isOk());
            for (var stream : List.of(first, second)) {
                var last = stream.next();
                assertThat(last.status()).isEqualTo(CANCELLED);
                assertThat(last.location()).isNull();
                assertThat(last.etaSeconds()).isNull();
                assertThat(stream.next()).isNull();
            }
        }
        sendPing(near, 28.61);
        try (var reconnect = connect(order)) {
            var closed = reconnect.next();
            assertThat(closed.status()).isEqualTo(CANCELLED);
            assertThat(closed.riderId()).isNull();
            assertThat(closed.location()).isNull();
            assertThat(reconnect.next()).isNull();
        }
    }

    @Test
    void lostHeartbeatRemovesCoordinatesAndNewPingRestoresThem() throws Exception {
        UUID order = assignedOrder();
        try (var stream = connect(order)) {
            assertThat(stream.next().location()).isNotNull();
            redis.opsForZSet().remove(keys.lastSeenKey(), near.getId().toString());
            var offline = stream.next();
            assertThat(offline.locationStatus()).isEqualTo(LocationStatus.OFFLINE);
            assertThat(offline.location()).isNull();
            assertThat(offline.etaSeconds()).isNull();
            sendPing(near, 28.615);
            var recovered = stream.next();
            assertThat(recovered.locationStatus()).isEqualTo(LocationStatus.ONLINE);
            assertThat(recovered.location().lat()).isEqualByComparingTo("28.615");
            assertThat(recovered.etaSeconds()).isPositive();
            change(restaurant, order, "CANCELLED").andExpect(status().isOk());
            assertThat(stream.next().status()).isEqualTo(CANCELLED);
        }
    }

    @Test
    void locationStoreFailureDoesNotFabricateAnOfflineRiderOrLoseOrderStatus() throws Exception {
        UUID order = assignedOrder();
        redis.opsForValue().set(keys.positionsKey(), "wrong-type");
        try (var stream = connect(order)) {
            var event = stream.next();
            assertThat(event.status()).isEqualTo(READY);
            assertThat(event.locationStatus()).isEqualTo(LocationStatus.UNAVAILABLE);
            assertThat(event.location()).isNull();
            assertThat(event.etaSeconds()).isNull();
            redis.delete(keys.positionsKey());
            sendPing(near, 28.615);
            assertThat(stream.next().locationStatus()).isEqualTo(LocationStatus.ONLINE);
            change(restaurant, order, "CANCELLED").andExpect(status().isOk());
            assertThat(stream.next().status()).isEqualTo(CANCELLED);
        }
    }

    @Test
    void subscribersToDifferentOrdersOnlyReceiveTheirOwnRiders() throws Exception {
        UUID first = assignedOrder();
        sendPing(far, 28.628);
        UUID second = ready();
        worker.runOnce();
        accept(far, offer(far)).andExpect(status().isOk());
        try (var a = connect(first); var b = connect(second)) {
            assertThat(a.next().riderId()).isEqualTo(near.getId());
            assertThat(b.next().riderId()).isEqualTo(far.getId());
            sendPing(near, 28.616);
            sendPing(far, 28.625);
            assertThat(a.next().location().lat()).isEqualByComparingTo("28.616");
            assertThat(b.next().location().lat()).isEqualByComparingTo("28.625");
            change(restaurant, first, "CANCELLED").andExpect(status().isOk());
            change(restaurant, second, "CANCELLED").andExpect(status().isOk());
            assertThat(a.next().status()).isEqualTo(CANCELLED);
            assertThat(b.next().status()).isEqualTo(CANCELLED);
        }
    }

    @Test
    void onlyTheOwningCustomerCanOpenTheStream() throws Exception {
        UUID order = ready();
        var other = actors.saveAndFlush(new Actor(ActorRole.CUSTOMER));
        var admin = actors.saveAndFlush(new Actor(ActorRole.ADMIN));
        checkError(order.toString(), null, 401, "UNAUTHORIZED");
        checkError(order.toString(), "Bearer invalid.jwt.token", 401, "UNAUTHORIZED");
        checkError("bad-uuid", bearer(customer), 400, "BAD_REQUEST");
        checkError(order.toString(), bearer(other), 404, "NOT_FOUND");
        checkError(UUID.randomUUID().toString(), bearer(customer), 404, "NOT_FOUND");
        for (var caller : List.of(near, restaurant, admin)) {
            checkError(order.toString(), bearer(caller), 403, "FORBIDDEN");
        }
    }

    @Test
    void jwtExpiryClosesAnActiveStream() throws Exception {
        UUID order = ready();
        var shortLife = new JwtProperties(jwtProperties.issuer(), jwtProperties.audience(),
                3, jwtProperties.secretBase64());
        String token = new JwtService(encoder, shortLife).issueToken(customer);
        try (var stream = connect(order, "Bearer " + token)) {
            assertThat(stream.next().status()).isEqualTo(READY);
            assertThat(stream.next()).isNull();
        }
        checkError(order.toString(), "Bearer " + token, 401, "UNAUTHORIZED");
        checkError(UUID.randomUUID().toString(), "Bearer " + token, 401, "UNAUTHORIZED");
    }

    @Test
    void docsExposeTheEventStreamAndEtaSchema() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/orders/{id}/track'].get.responses['200'].content['text/event-stream']").exists())
                .andExpect(jsonPath("$.components.schemas.TrackingEvent.properties.eta_seconds").exists());
    }

    private void checkError(String id, String auth, int statusCode, String code) throws Exception {
        var request = get("/api/orders/{id}/track", id).accept(MediaType.TEXT_EVENT_STREAM);
        if (auth != null) request.header("Authorization", auth);
        mvc.perform(request).andExpect(status().is(statusCode))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error.code").value(code))
                .andExpect(header().exists("X-Request-Id"));
    }

    private UUID assignedOrder() throws Exception {
        sendPing(near, 28.614);
        UUID order = ready();
        worker.runOnce();
        accept(near, offer(near)).andExpect(status().isOk());
        return order;
    }

    private void sendPing(Actor rider, double lat) throws Exception {
        mvc.perform(post("/api/riders/{id}/location", rider.getId()).header("Authorization", bearer(rider))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"lat\":" + lat + ",\"lng\":77.2090}")).andExpect(status().isOk());
    }

    private Stream connect(UUID orderId) throws Exception {
        return connect(orderId, bearer(customer));
    }

    private Stream connect(UUID orderId, String authorization) throws Exception {
        var client = HttpClient.newHttpClient();
        var request = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + port + "/api/orders/" + orderId + "/track"))
                .timeout(Duration.ofSeconds(8)).header("Authorization", authorization)
                .header("Accept", "text/event-stream").GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != 200) {
            String error = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
            response.body().close();
            client.close();
            throw new AssertionError("Unexpected HTTP " + response.statusCode() + " " + error);
        }
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/event-stream");
        return new Stream(client, response.body());
    }

    private final class Stream implements AutoCloseable {
        private final HttpClient client;
        private final BufferedReader reader;
        private final InputStream body;

        Stream(HttpClient client, InputStream body) {
            this.client = client;
            this.body = body;
            this.reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
        }

        TrackingEvent next() throws Exception {
            var task = new FutureTask<TrackingEvent>(() -> {
                String event = null;
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("event:")) event = line.substring(6).trim();
                    if (line.startsWith("data:")) {
                        assertThat(event).isEqualTo("tracking");
                        return json.readValue(line.substring(5).stripLeading(), TrackingEvent.class);
                    }
                }
                return null;
            });
            Thread.startVirtualThread(task);
            return task.get(6, TimeUnit.SECONDS);
        }

        @Override
        public void close() throws IOException {
            body.close();
            client.shutdownNow();
        }
    }
}
