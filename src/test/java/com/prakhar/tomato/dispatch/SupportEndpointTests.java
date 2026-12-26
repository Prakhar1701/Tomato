package com.prakhar.tomato.dispatch;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.support.SupportProviderStub;
import com.prakhar.tomato.support.SupportService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Reuse M4's committed fixtures, isolated PostgreSQL schema and isolated real Redis keys.
@SpringBootTest(properties = {"app.support.ai.api-key=fake-support-test-key", "app.support.ai.timeout=1s"})
@AutoConfigureMockMvc
class SupportEndpointTests extends DispatchTestSupport {
    private static final SupportProviderStub PROVIDER = startProvider();
    @Autowired
    JsonMapper json;
    @Autowired
    SupportService support;

    private static SupportProviderStub startProvider() {
        try {
            return new SupportProviderStub();
        } catch (java.io.IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void provider(DynamicPropertyRegistry registry) {
        registry.add("app.support.ai.endpoint", () -> PROVIDER.endpoint().toString());
    }

    @AfterAll
    static void closeProvider() {
        PROVIDER.close();
    }

    @BeforeEach
    void resetProvider() {
        PROVIDER.reset();
    }

    @Test
    void whereAnswerUsesTheExecutedToolFactsAndIgnoresModelClaims() throws Exception {
        UUID order = paidOrder();
        ask(customer, order, "Where is my order?")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.id").value(order.toString()))
                .andExpect(jsonPath("$.order.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.order.total").value(250.00))
                .andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.containsString("ACCEPTED")))
                .andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("DELIVERED"))))
                .andExpect(jsonPath("$.delay.reason").value("PREPARATION_PENDING"))
                .andExpect(jsonPath("$.delay.lateness").value("UNKNOWN"))
                .andExpect(jsonPath("$.tool_calls[0].id").value("call_fixture_1"))
                .andExpect(jsonPath("$.tool_calls[0].name").value("get_order_status"))
                .andExpect(jsonPath("$.tracking_url").value("/api/orders/" + order + "/track"));
        assertThat(PROVIDER.calls.get()).isEqualTo(1);
        assertThat(PROVIDER.requests.getFirst()).doesNotContain(order.toString(), customer.getId().toString());
    }

    @Test
    void whyAnswerClassifiesAStoredWaitWithoutClaimingAKnownDeadlineOrTraffic() throws Exception {
        UUID order = ready();
        db.update("UPDATE orders SET status_changed_at=clock_timestamp()-INTERVAL '120 seconds' WHERE id=?", order);
        PROVIDER.response = SupportProviderStub.tool("explain_order_delay", "{}");
        var result = ask(customer, order, "Why is it late?").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("READY"))
                .andExpect(jsonPath("$.delay.reason").value("RIDER_ASSIGNMENT_PENDING"))
                .andExpect(jsonPath("$.delay.lateness").value("UNKNOWN"))
                .andExpect(jsonPath("$.tool_calls[0].name").value("explain_order_delay"))
                .andReturn();
        var reply = json.readTree(result.getResponse().getContentAsString());
        assertThat(reply.get("delay").get("age_in_status_seconds").asLong()).isGreaterThanOrEqualTo(120);
        assertThat(reply.get("answer").asString()).contains("cannot confirm whether it is late")
                .doesNotContain("traffic", "overloaded", "no riders available");
        assertThat(count("dispatch_jobs WHERE order_id=? AND processed_at IS NULL", order)).isEqualTo(1);
        assertThat(count("rider_offers WHERE order_id=?", order)).isZero();
    }

    @Test
    void paymentConfirmationAndRestaurantAcceptanceAreDistinguished() throws Exception {
        UUID order = placed();
        ask(customer, order, "where?").andExpect(status().isOk())
                .andExpect(jsonPath("$.delay.reason").value("PAYMENT_PENDING"));
        db.update("UPDATE orders SET paid_at=clock_timestamp() WHERE id=?", order);
        ask(customer, order, "where?").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("PLACED"))
                .andExpect(jsonPath("$.delay.reason").value("RESTAURANT_ACCEPTANCE_PENDING"));
    }

    @Test
    void aLiveOfferAndAnExpiredOfferProduceDifferentEvidence() throws Exception {
        ping(near, 28.614);
        UUID order = ready();
        worker.runOnce();
        ask(customer, order, "where?").andExpect(status().isOk())
                .andExpect(jsonPath("$.delay.reason").value("RIDER_ACCEPTANCE_PENDING"))
                .andExpect(jsonPath("$.order.live_offer").value(true))
                .andExpect(jsonPath("$.order.location").isEmpty());
        expire(order);
        worker.runOnce();
        ask(customer, order, "where?").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.live_offer").value(false))
                .andExpect(jsonPath("$.order.expired_offers").value(1))
                .andExpect(jsonPath("$.delay.reason").value("RIDER_ASSIGNMENT_PENDING"));
    }

    @Test
    void assignedRiderMovementIsReadFromRealRedis() throws Exception {
        UUID order = assigned();
        ask(customer, order, "where?").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.rider_id").value(near.getId().toString()))
                .andExpect(jsonPath("$.order.location_status").value("ONLINE"))
                .andExpect(jsonPath("$.order.location.lat").value(28.614))
                .andExpect(jsonPath("$.delay.reason").value("PICKUP_PENDING"));
        change(near, order, "PICKED_UP").andExpect(status().isOk());
        ping(near, 28.619);
        ask(customer, order, "where?").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("PICKED_UP"))
                .andExpect(jsonPath("$.order.location.lat").value(28.619))
                .andExpect(jsonPath("$.delay.reason").value("DELIVERY_IN_PROGRESS"));
    }

    @Test
    void stalePresenceAndRedisFailureAreDistinctAndRecoverable() throws Exception {
        UUID order = assigned();
        redis.opsForZSet().remove(keys.lastSeenKey(), near.getId().toString());
        ask(customer, order, "where?").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.location_status").value("OFFLINE"))
                .andExpect(jsonPath("$.order.location").isEmpty())
                .andExpect(jsonPath("$.delay.reason").value("RIDER_LOCATION_STALE"));
        redis.opsForValue().set(keys.positionsKey(), "wrong-type");
        ask(customer, order, "where?").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.location_status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.delay.reason").value("LOCATION_UNAVAILABLE"));
        redis.delete(keys.positionsKey());
        ping(near, 28.619);
        ask(customer, order, "where?").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.location_status").value("ONLINE"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"DELIVERED", "CANCELLED"})
    void terminalOrdersDoNotExposeLiveCoordinates(String terminal) throws Exception {
        UUID order = assigned();
        if (terminal.equals("DELIVERED")) {
            change(near, order, "PICKED_UP").andExpect(status().isOk());
            change(near, order, terminal).andExpect(status().isOk());
        } else {
            change(restaurant, order, terminal).andExpect(status().isOk());
        }
        redis.opsForValue().set(keys.positionsKey(), "wrong-type");
        ask(customer, order, "where?").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value(terminal))
                .andExpect(jsonPath("$.order.rider_id").isEmpty())
                .andExpect(jsonPath("$.order.location").isEmpty())
                .andExpect(jsonPath("$.order.location_status").value("FINISHED"));
    }

    @Test
    void statusIsReadAgainAfterTheProviderResponds() throws Exception {
        UUID order = paidOrder();
        PROVIDER.onRequest = () -> db.update(
                "UPDATE orders SET status='CANCELLED', status_changed_at=clock_timestamp() WHERE id=?", order);
        ask(customer, order, "where?").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("CANCELLED"))
                .andExpect(jsonPath("$.delay.reason").value("CANCELLED"));
    }

    @Test
    void anotherCustomersOrderAndAMissingOrderFailBeforeCallingTheProvider() throws Exception {
        UUID order = paidOrder();
        Actor other = actors.saveAndFlush(new Actor(ActorRole.CUSTOMER));
        ask(other, order, "where?").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        ask(customer, UUID.randomUUID(), "where?").andExpect(status().isNotFound());
        assertThat(PROVIDER.calls.get()).isZero();
    }

    @ParameterizedTest
    @EnumSource(value = ActorRole.class, names = {"ADMIN", "RESTAURANT", "RIDER"})
    void otherRolesCannotAskForCustomerSupport(ActorRole role) throws Exception {
        Actor caller = role == ActorRole.RESTAURANT ? restaurant
                : role == ActorRole.RIDER ? near : actors.saveAndFlush(new Actor(role));
        ask(caller, paidOrder(), "where?").andExpect(status().isForbidden());
        assertThat(PROVIDER.calls.get()).isZero();
    }

    @Test
    void authenticationIsRequired() throws Exception {
        for (String token : List.of("", "Bearer invalid.jwt.token")) {
            var request = post("/api/support/ask").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"order_id\":\"" + UUID.randomUUID() + "\",\"question\":\"where?\"}");
            if (!token.isEmpty()) request.header("Authorization", token);
            mvc.perform(request).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        }
        assertThat(PROVIDER.calls.get()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{broken", "null", "{\"order_id\":\"bad\",\"question\":\"where?\"}",
            "{\"order_id\":\"00000000-0000-0000-0000-000000000000\",\"question\":\" \"}"})
    void invalidRequestsUseTheExistingErrorEnvelope(String body) throws Exception {
        mvc.perform(post("/api/support/ask").header("Authorization", bearer(customer))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").exists())
                .andExpect(header().exists("X-Request-Id"));
        assertThat(PROVIDER.calls.get()).isZero();
    }

    @Test
    void oversizedQuestionsAreRejectedBeforeProviderAccess() throws Exception {
        ask(customer, paidOrder(), "x".repeat(501)).andExpect(status().isBadRequest());
        assertThat(PROVIDER.calls.get()).isZero();
    }

    @Test
    void malformedOrForgedToolCallsFailWithoutChangingTheOrder() throws Exception {
        UUID order = paidOrder();
        PROVIDER.response = SupportProviderStub.tool("get_order_status", "{\"order_id\":\"another-order\"}");
        ask(customer, order, "where?").andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("SUPPORT_AI_INVALID_RESPONSE"));
        assertThat(db.queryForObject("SELECT status FROM orders WHERE id=?", String.class, order)).isEqualTo("ACCEPTED");
    }

    @Test
    void unrelatedQuestionsHaveAnExplicitUnsupportedError() throws Exception {
        PROVIDER.response = SupportProviderStub.tool("unsupported_question", "{}");
        ask(customer, paidOrder(), "cancel my order").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("SUPPORT_QUESTION_UNSUPPORTED"));
    }

    @Test
    void providerQuotaAndTimeoutUseConsistentErrors() throws Exception {
        UUID order = paidOrder();
        PROVIDER.status = 429;
        ask(customer, order, "where?").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("SUPPORT_AI_RATE_LIMITED"));
        PROVIDER.status = 200;
        PROVIDER.delayMillis = 1500;
        ask(customer, order, "where?").andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.error.code").value("SUPPORT_AI_TIMEOUT"));
    }

    @Test
    void serviceArgumentsCannotOverrideTheAuthenticatedCustomer() {
        var original = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(customer.getId().toString(),
                "unused", List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
        SecurityContextHolder.setContext(context);
        try {
            assertThatThrownBy(() -> support.ask(UUID.randomUUID(), UUID.randomUUID(), "where?"))
                    .isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.setContext(original);
        }
        assertThat(PROVIDER.calls.get()).isZero();
    }

    @Test
    void docsDescribeTheSupportRouteAndRequestFields() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/support/ask'].post.responses['200']").exists())
                .andExpect(jsonPath("$.components.schemas.SupportAskRequest.properties.order_id").exists())
                .andExpect(jsonPath("$.components.schemas.SupportAskResponse.properties.tool_calls").exists());
    }

    private UUID placed() {
        UUID id = UUID.randomUUID();
        tx.executeWithoutResult(s -> orders.insertIfAbsent(id, customer.getId(), restaurant.getId(),
                new java.math.BigDecimal("250.00"), 28.62, 77.21, id.toString(), "a".repeat(64)));
        return id;
    }

    private UUID assigned() throws Exception {
        ping(near, 28.614);
        UUID id = ready();
        worker.runOnce();
        accept(near, offer(near)).andExpect(status().isOk());
        return id;
    }

    private ResultActions ask(Actor caller, UUID orderId, String question) throws Exception {
        return mvc.perform(post("/api/support/ask").header("Authorization", bearer(caller))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("order_id", orderId, "question", question))));
    }
}
