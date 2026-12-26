package com.prakhar.tomato.orders;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRepository;
import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.dispatch.DispatchQueue;
import com.prakhar.tomato.restaurants.RestaurantService;
import com.prakhar.tomato.riders.RiderService;
import com.prakhar.tomato.security.JwtService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.admin-bootstrap.enabled=false", "spring.datasource.hikari.minimum-idle=0"})
@AutoConfigureMockMvc
@Transactional
class OrderStatusEndpointTests {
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
    private OrderService service;
    @Autowired
    private JwtService tokens;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @MockitoSpyBean(name = "dispatchQueue")
    private DispatchQueue queue;

    private OrderStatusFixtures.Fixture fixture;

    static Stream<Arguments> lateCancellations() {
        return Stream.of(ActorRole.CUSTOMER, ActorRole.RESTAURANT, ActorRole.ADMIN)
                .flatMap(role -> Stream.of(OrderStatus.PICKED_UP, OrderStatus.DELIVERED)
                        .map(current -> Arguments.of(role, current)));
    }

    static Stream<Arguments> terminalUpdates() {
        return Stream.of(
                Arguments.of(ActorRole.RESTAURANT, OrderStatus.CANCELLED, OrderStatus.ACCEPTED),
                Arguments.of(ActorRole.RESTAURANT, OrderStatus.CANCELLED, OrderStatus.READY),
                Arguments.of(ActorRole.RIDER, OrderStatus.DELIVERED, OrderStatus.PICKED_UP),
                Arguments.of(ActorRole.RESTAURANT, OrderStatus.DELIVERED, OrderStatus.READY));
    }

    static Stream<Arguments> skippedSteps() {
        return Stream.of(
                Arguments.of(ActorRole.RESTAURANT, OrderStatus.PLACED, OrderStatus.READY),
                Arguments.of(ActorRole.RIDER, OrderStatus.ACCEPTED, OrderStatus.PICKED_UP),
                Arguments.of(ActorRole.RIDER, OrderStatus.READY, OrderStatus.DELIVERED),
                Arguments.of(ActorRole.RESTAURANT, OrderStatus.READY, OrderStatus.ACCEPTED));
    }

    static Stream<Arguments> wrongRoles() {
        return Stream.of(
                Arguments.of(ActorRole.CUSTOMER, OrderStatus.ACCEPTED),
                Arguments.of(ActorRole.CUSTOMER, OrderStatus.READY),
                Arguments.of(ActorRole.RESTAURANT, OrderStatus.PICKED_UP),
                Arguments.of(ActorRole.RIDER, OrderStatus.CANCELLED),
                Arguments.of(ActorRole.ADMIN, OrderStatus.READY));
    }

    @BeforeEach
    void fixtures() {
        fixture = new TransactionTemplate(transactionManager).execute(status ->
                OrderStatusFixtures.create(actors, restaurants, riders, orders));
    }

    @AfterEach
    void cleanCommittedFixturesWhenTheTestHasNoOuterTransaction() {
        if (fixture != null && !TestTransaction.isActive()) {
            new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                    OrderStatusFixtures.delete(jdbc, fixture));
        }
    }

    @Test
    void unpaidOrderCannotBeAccepted() throws Exception {
        update(fixture.restaurant(), OrderStatus.ACCEPTED)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PAYMENT_REQUIRED"));
        assertThat(storedStatus()).isEqualTo("PLACED");
        assertThat(jobCount()).isZero();
    }

    @Test
    void restaurantAcceptsPaidOrderAndMarksItReadyWithOneDurableJob() throws Exception {
        seed(OrderStatus.PLACED, true, false);
        Instant before = changedAt();
        update(fixture.restaurant(), OrderStatus.ACCEPTED)
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        assertThat(changedAt()).isAfter(before);

        update(fixture.restaurant(), OrderStatus.READY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(fixture.orderId().toString()))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.total").value(250.00));
        assertThat(storedStatus()).isEqualTo("READY");
        assertThat(jobCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT processed_at FROM dispatch_jobs WHERE order_id = ?",
                Timestamp.class, fixture.orderId())).isNull();
    }

    @Test
    void assignedRiderPicksUpAndDelivers() throws Exception {
        seed(OrderStatus.READY, true, true);
        update(fixture.rider(), OrderStatus.PICKED_UP)
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PICKED_UP"));
        update(fixture.rider(), OrderStatus.DELIVERED)
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DELIVERED"));
        update(fixture.rider(), OrderStatus.DELIVERED).andExpect(status().isOk());
        assertThat(storedStatus()).isEqualTo("DELIVERED");
    }

    @Test
    void riderCannotSupplyTheirOwnAssignmentInTheRequest() throws Exception {
        seed(OrderStatus.READY, true, false);
        update(fixture.rider(), fixture.orderId(), """
                {"status":"PICKED_UP","assigned_rider_id":"%s"}
                """.formatted(fixture.rider().getId()))
                .andExpect(status().isNotFound());
        assertThat(storedStatus()).isEqualTo("READY");
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"PLACED", "ACCEPTED"})
    void customerCanCancelBeforeReady(OrderStatus current) throws Exception {
        seed(current, current != OrderStatus.PLACED, false);
        update(fixture.customer(), OrderStatus.CANCELLED)
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"PLACED", "ACCEPTED", "READY"})
    void restaurantCanCancelBeforePickup(OrderStatus current) throws Exception {
        seed(current, current != OrderStatus.PLACED, false);
        update(fixture.restaurant(), OrderStatus.CANCELLED).andExpect(status().isOk());
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"PLACED", "ACCEPTED", "READY"})
    void adminCanCancelBeforePickup(OrderStatus current) throws Exception {
        seed(current, current != OrderStatus.PLACED, false);
        update(fixture.admin(), OrderStatus.CANCELLED).andExpect(status().isOk());
    }

    @Test
    void customerCannotCancelReadyFood() throws Exception {
        seed(OrderStatus.READY, true, false);
        update(fixture.customer(), OrderStatus.CANCELLED)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CANCELLATION_NOT_ALLOWED"));
        assertThat(storedStatus()).isEqualTo("READY");
    }

    @ParameterizedTest
    @MethodSource("lateCancellations")
    void cancellationIsRejectedAfterPickup(ActorRole role, OrderStatus current) throws Exception {
        seed(current, true, true);
        update(fixture.actor(role), OrderStatus.CANCELLED)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_ORDER_TRANSITION"));
        assertThat(storedStatus()).isEqualTo(current.name());
    }

    @ParameterizedTest
    @MethodSource("terminalUpdates")
    void terminalOrdersCannotBeReopened(ActorRole role, OrderStatus current, OrderStatus target) throws Exception {
        seed(current, true, true);
        update(fixture.actor(role), target)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_ORDER_TRANSITION"));
        assertThat(storedStatus()).isEqualTo(current.name());
    }

    @ParameterizedTest
    @MethodSource("skippedSteps")
    void skippedAndBackwardStepsAreRejected(ActorRole role, OrderStatus current, OrderStatus target) throws Exception {
        seed(current, true, true);
        update(fixture.actor(role), target).andExpect(status().isConflict());
        assertThat(storedStatus()).isEqualTo(current.name());
    }

    @ParameterizedTest
    @MethodSource("wrongRoles")
    void roleCannotRequestAnotherRolesAction(ActorRole role, OrderStatus target) throws Exception {
        seed(OrderStatus.READY, true, true);
        update(fixture.actor(role), target)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    void sameStateRetryStillRequiresPermissionForTheTarget() throws Exception {
        seed(OrderStatus.READY, true, false);
        update(fixture.customer(), OrderStatus.READY).andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(strings = {"customer", "restaurant", "rider"})
    void unrelatedActorsCannotUpdateTheOrder(String role) throws Exception {
        seed(OrderStatus.READY, true, true);
        Actor caller = switch (role) {
            case "customer" -> fixture.otherCustomer();
            case "restaurant" -> fixture.otherRestaurant();
            case "rider" -> fixture.otherRider();
            default -> throw new IllegalArgumentException();
        };
        update(caller, OrderStatus.CANCELLED)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    @ParameterizedTest
    @EnumSource(ActorRole.class)
    void missingOrdersAreNotFoundForEveryRole(ActorRole role) throws Exception {
        update(fixture.actor(role), UUID.randomUUID(), "{\"status\":\"CANCELLED\"}")
                .andExpect(status().isNotFound());
    }

    @Test
    void authenticationIsRequired() throws Exception {
        mvc.perform(post("/api/orders/{id}/status", fixture.orderId())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"CANCELLED\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void invalidUuidIsBadRequest() throws Exception {
        mvc.perform(post("/api/orders/not-a-uuid/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issueToken(fixture.customer()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"CANCELLED\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownStatusIsBadRequest() throws Exception {
        update(fixture.restaurant(), fixture.orderId(), "{\"status\":\"COOKING\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("BAD_REQUEST"));
    }

    @Test
    void missingStatusIsValidationError() throws Exception {
        update(fixture.restaurant(), fixture.orderId(), "{}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    void requestCannotSupplyPaymentConfirmation() throws Exception {
        update(fixture.restaurant(), fixture.orderId(), """
                {"status":"ACCEPTED","paid":true,"paid_at":"2026-01-01T00:00:00Z"}
                """)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("PAYMENT_REQUIRED"));
        assertThat(storedStatus()).isEqualTo("PLACED");
    }

    @Test
    void repeatedReadyDoesNotCreateAnotherJobOrChangeTheTimestamp() throws Exception {
        seed(OrderStatus.ACCEPTED, true, false);
        update(fixture.restaurant(), OrderStatus.READY).andExpect(status().isOk());
        Instant timestamp = changedAt();
        update(fixture.restaurant(), OrderStatus.READY).andExpect(status().isOk());
        assertThat(changedAt()).isEqualTo(timestamp);
        assertThat(jobCount()).isEqualTo(1);
    }

    @Test
    void repeatedCancellationIsAnAuthorizedNoOp() throws Exception {
        update(fixture.customer(), OrderStatus.CANCELLED).andExpect(status().isOk());
        Instant timestamp = changedAt();
        update(fixture.customer(), OrderStatus.CANCELLED).andExpect(status().isOk());
        assertThat(changedAt()).isEqualTo(timestamp);
    }

    @Test
    void restaurantMayCancelReadyOrderWhileTheWorkerMustRecheckItsState() throws Exception {
        seed(OrderStatus.ACCEPTED, true, false);
        update(fixture.restaurant(), OrderStatus.READY).andExpect(status().isOk());
        update(fixture.restaurant(), OrderStatus.CANCELLED).andExpect(status().isOk());
        assertThat(storedStatus()).isEqualTo("CANCELLED");
        assertThat(jobCount()).isEqualTo(1);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void queueFailureRollsBackReadyAndItsTimestamp() throws Exception {
        seed(OrderStatus.ACCEPTED, true, false);
        Instant timestamp = changedAt();
        DispatchQueue target = AopTestUtils.getUltimateTargetObject(queue);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("simulated failure after queue insert");
        }).when(target).enqueue(fixture.orderId());

        update(fixture.restaurant(), OrderStatus.READY)
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"));

        assertThat(storedStatus()).isEqualTo("ACCEPTED");
        assertThat(changedAt()).isEqualTo(timestamp);
        assertThat(jobCount()).isZero();
        mvc.perform(get("/api/orders/{id}", fixture.orderId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issueToken(fixture.customer())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"actor_id", "role"})
    void serviceArgumentsMustMatchTheSecurityContext(String forged) {
        var original = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                fixture.customer().getId().toString(), "unused", List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
        SecurityContextHolder.setContext(context);
        try {
            UUID actorId = forged.equals("actor_id") ? fixture.otherCustomer().getId() : fixture.customer().getId();
            ActorRole role = forged.equals("role") ? ActorRole.ADMIN : ActorRole.CUSTOMER;
            assertThatThrownBy(() -> service.updateStatus(fixture.orderId(), actorId, role, OrderStatus.CANCELLED))
                    .isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.setContext(original);
        }
    }

    @Test
    void databaseAlsoRejectsAcceptanceWithoutPayment() {
        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET status = 'ACCEPTED' WHERE id = ?", fixture.orderId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("orders_payment_required");
    }

    @Test
    void databaseAlsoRejectsPickupWithoutAssignment() {
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE orders SET status = 'PICKED_UP', paid_at = CURRENT_TIMESTAMP WHERE id = ?
                """, fixture.orderId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("orders_delivery_requires_rider");
    }

    private void seed(OrderStatus state, boolean paid, boolean assigned) {
        OrderStatusFixtures.seed(jdbc, fixture, state, paid, assigned);
        entityManager.clear();
    }

    private ResultActions update(Actor actor, OrderStatus target) throws Exception {
        return update(actor, fixture.orderId(), "{\"status\":\"" + target.name() + "\"}");
    }

    private ResultActions update(Actor actor, UUID id, String body) throws Exception {
        return mvc.perform(post("/api/orders/{id}/status", id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issueToken(actor))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void flushTestTransaction() {
        if (TestTransaction.isActive()) {
            entityManager.flush();
        }
    }

    private String storedStatus() {
        flushTestTransaction();
        return jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, fixture.orderId());
    }

    private Instant changedAt() {
        flushTestTransaction();
        return jdbc.queryForObject("SELECT status_changed_at FROM orders WHERE id = ?",
                Timestamp.class, fixture.orderId()).toInstant();
    }

    private long jobCount() {
        flushTestTransaction();
        return jdbc.queryForObject("SELECT count(*) FROM dispatch_jobs WHERE order_id = ?",
                Long.class, fixture.orderId());
    }
}
