package com.prakhar.tomato.orders;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRepository;
import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.restaurants.RestaurantService;
import com.prakhar.tomato.security.JwtService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.admin-bootstrap.enabled=false")
@AutoConfigureMockMvc
@Transactional
class OrderReadTests {
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ActorRepository actors;
    @Autowired
    private RestaurantService restaurants;
    @Autowired
    private OrderService orders;
    @Autowired
    private JwtService tokens;
    @Autowired
    private JsonMapper json;
    @Autowired
    private EntityManager entityManager;

    private Actor customer;
    private Actor otherCustomer;
    private Actor restaurant;
    private Actor otherRestaurant;
    private Actor admin;
    private Actor rider;
    private UUID orderId;
    private UUID otherOrderId;
    private String creationBody;

    @BeforeEach
    void fixtures() throws Exception {
        customer = actor(ActorRole.CUSTOMER);
        otherCustomer = actor(ActorRole.CUSTOMER);
        restaurant = actor(ActorRole.RESTAURANT);
        otherRestaurant = actor(ActorRole.RESTAURANT);
        admin = actor(ActorRole.ADMIN);
        rider = actor(ActorRole.RIDER);
        restaurants.createProfile(restaurant, 28.6139, 77.2090);
        restaurants.createProfile(otherRestaurant, 28.6139, 77.2090);
        entityManager.flush();

        creationBody = create(customer, restaurant.getId(), "read-owner")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        orderId = UUID.fromString(json.readTree(creationBody).get("id").asString());
        String otherBody = create(otherCustomer, otherRestaurant.getId(), "read-other")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        otherOrderId = UUID.fromString(json.readTree(otherBody).get("id").asString());
    }

    @Test
    void customerCanReadTheirOwnOrderWithoutInternalIdempotencyFields() throws Exception {
        read(customer, orderId)
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(orderId.toString()))
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.total").value(250.00))
                .andExpect(jsonPath("$.idempotencyKey").doesNotExist())
                .andExpect(jsonPath("$.idempotency_key").doesNotExist())
                .andExpect(jsonPath("$.requestFingerprint").doesNotExist())
                .andExpect(jsonPath("$.request_fingerprint").doesNotExist());
    }

    @Test
    void restaurantCanReadOrdersPlacedWithThatRestaurant() throws Exception {
        read(restaurant, orderId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(orderId.toString()));
    }

    @Test
    void adminCanReadOrdersAcrossCustomersAndRestaurants() throws Exception {
        for (UUID id : List.of(orderId, otherOrderId)) {
            read(admin, id).andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(id.toString()));
        }
    }

    @Test
    void anotherCustomerGetsNotFound() throws Exception {
        expectNotFound(read(otherCustomer, orderId));
    }

    @Test
    void anotherRestaurantGetsNotFound() throws Exception {
        expectNotFound(read(otherRestaurant, orderId));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void riderIsDeniedForExistingAndMissingOrders(boolean existing) throws Exception {
        read(rider, existing ? orderId : UUID.randomUUID())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @ParameterizedTest
    @EnumSource(value = ActorRole.class, names = {"CUSTOMER", "RESTAURANT", "ADMIN"})
    void missingOrdersUseTheSameNotFoundResponse(ActorRole role) throws Exception {
        Actor caller = switch (role) {
            case CUSTOMER -> customer;
            case RESTAURANT -> restaurant;
            case ADMIN -> admin;
            case RIDER -> throw new IllegalArgumentException();
        };
        expectNotFound(read(caller, UUID.randomUUID()));
    }

    @Test
    void missingAuthenticationIsRejected() throws Exception {
        mvc.perform(get("/api/orders/{id}", orderId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    void invalidJwtIsRejected() throws Exception {
        mvc.perform(get("/api/orders/{id}", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.value"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void invalidOrderUuidReturnsConsistentBadRequest() throws Exception {
        mvc.perform(get("/api/orders/not-a-uuid")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issueToken(customer)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"));
    }

    @Test
    void getReturnsCurrentStateWhilePostKeepsItsOriginalCreationResponse() throws Exception {
        entityManager.createNativeQuery("UPDATE orders SET status = 'CANCELLED' WHERE id = :id")
                .setParameter("id", orderId).executeUpdate();
        entityManager.clear();

        read(customer, orderId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        create(customer, restaurant.getId(), "read-owner")
                .andExpect(status().isCreated()).andExpect(content().string(creationBody));
    }

    @Test
    void queryParametersCannotOverrideTheAuthenticatedIdentityOrRole() throws Exception {
        mvc.perform(get("/api/orders/{id}", orderId)
                        .param("customer_id", customer.getId().toString())
                        .param("actorId", customer.getId().toString())
                        .param("role", "ADMIN")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issueToken(otherCustomer)))
                .andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @ValueSource(strings = {"actor_id", "role"})
    void serviceRejectsArgumentsThatDoNotMatchTheSecurityContext(String forgedArgument) {
        var original = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                customer.getId().toString(), "unused", List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
        SecurityContextHolder.setContext(context);
        try {
            UUID suppliedId = forgedArgument.equals("actor_id") ? otherCustomer.getId() : customer.getId();
            ActorRole suppliedRole = forgedArgument.equals("role") ? ActorRole.ADMIN : ActorRole.CUSTOMER;
            assertThatThrownBy(() -> orders.get(orderId, suppliedId, suppliedRole))
                    .isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.setContext(original);
        }
    }

    private Actor actor(ActorRole role) {
        return actors.saveAndFlush(new Actor(role));
    }

    private ResultActions read(Actor caller, UUID id) throws Exception {
        return mvc.perform(get("/api/orders/{id}", id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issueToken(caller)));
    }

    private ResultActions create(Actor caller, UUID restaurantId, String key) throws Exception {
        return mvc.perform(post("/api/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issueToken(caller))
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"restaurant_id":"%s", "total":250.00, "delivery":{"lat":28.6200,"lng":77.2100}}
                        """.formatted(restaurantId)));
    }

    private void expectNotFound(ResultActions result) throws Exception {
        result.andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.error.message").value("Order not found"))
                .andExpect(jsonPath("$.error.fields").isEmpty())
                .andExpect(jsonPath("$.error.request_id").exists());
    }
}
