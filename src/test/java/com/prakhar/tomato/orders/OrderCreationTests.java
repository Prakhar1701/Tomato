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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.admin-bootstrap.enabled=false")
@AutoConfigureMockMvc
@Transactional
class OrderCreationTests {
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ActorRepository actors;
    @Autowired
    private RestaurantService restaurants;
    @Autowired
    private OrderRepository orders;
    @Autowired
    private JwtService tokens;
    @Autowired
    private JsonMapper json;
    @Autowired
    private EntityManager entityManager;

    private Actor customer;
    private UUID restaurantId;

    @BeforeEach
    void fixtures() {
        customer = actors.saveAndFlush(new Actor(ActorRole.CUSTOMER));
        Actor restaurant = actors.saveAndFlush(new Actor(ActorRole.RESTAURANT));
        restaurants.createProfile(restaurant, 28.6139, 77.2090);
        entityManager.flush();
        restaurantId = restaurant.getId();
    }

    @Test
    void createsPlacedOrderWithRequiredResponseAndStoredOwnership() throws Exception {
        String body = create(customer, "create-one", request("250.00"))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.total").value(250.00))
                .andReturn().getResponse().getContentAsString();

        UUID id = UUID.fromString(json.readTree(body).get("id").asText());
        entityManager.clear();
        Order saved = orders.findById(id).orElseThrow();
        assertThat(saved.getCustomerId()).isEqualTo(customer.getId());
        assertThat(saved.getRestaurantId()).isEqualTo(restaurantId);
        assertThat(saved.getTotal()).isEqualByComparingTo(new BigDecimal("250.00"));
        assertThat(saved.getStatus()).isEqualTo(OrderStatus.PLACED);
        assertThat(saved.getDeliveryLatitude()).isEqualTo(28.6200);
        assertThat(saved.getDeliveryLongitude()).isEqualTo(77.2100);
        assertThat(saved.getCreatedAt()).isNotNull();
    }

    @Test
    void identicalRetryReturnsSameBodyAndCreatesOnlyOneRow() throws Exception {
        long before = orders.count();
        String first = create(customer, "retry-one", request("250.00"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();

        create(customer, "retry-one", request("250.00"))
                .andExpect(status().isCreated())
                .andExpect(content().string(first));

        assertThat(orders.count()).isEqualTo(before + 1);
    }

    @Test
    void formattingAndEquivalentDecimalScalesDoNotChangeTheRequest() throws Exception {
        String first = create(customer, "canonical-retry", request("250"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String reordered = """
                { "delivery": { "lng": 77.210, "lat": 28.62 },
                  "total": 250.0, "restaurant_id": "%s" }
                """.formatted(restaurantId);

        create(customer, "canonical-retry", reordered)
                .andExpect(status().isCreated()).andExpect(content().string(first));
    }

    @ParameterizedTest
    @ValueSource(strings = {"total", "restaurant", "latitude", "longitude"})
    void changedRequestWithSameKeyReturnsConflict(String changedField) throws Exception {
        create(customer, "conflict", request("250.00")).andExpect(status().isCreated());
        long before = orders.count();
        String changed = switch (changedField) {
            case "total" -> request("251.00");
            case "restaurant" -> request("250.00").replace(restaurantId.toString(), UUID.randomUUID().toString());
            case "latitude" -> request("250.00").replace("28.6200", "28.6300");
            case "longitude" -> request("250.00").replace("77.2100", "77.2200");
            default -> throw new IllegalArgumentException();
        };

        create(customer, "conflict", changed)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("IDEMPOTENCY_CONFLICT"));
        assertThat(orders.count()).isEqualTo(before);
    }

    @Test
    void differentKeysCreateDifferentOrders() throws Exception {
        String first = create(customer, "first-key", request("250.00"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String second = create(customer, "second-key", request("250.00"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(first).get("id").asText())
                .isNotEqualTo(json.readTree(second).get("id").asText());
    }

    @Test
    void differentCustomersCanUseTheSameKeyIndependently() throws Exception {
        Actor other = actors.saveAndFlush(new Actor(ActorRole.CUSTOMER));
        String first = create(customer, "shared-key", request("250.00"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String second = create(other, "shared-key", request("250.00"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(first).get("id").asText())
                .isNotEqualTo(json.readTree(second).get("id").asText());
    }

    @Test
    void missingAuthenticationIsRejected() throws Exception {
        mvc.perform(post("/api/orders").header("Idempotency-Key", "anonymous")
                        .contentType(MediaType.APPLICATION_JSON).content(request("250.00")))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @EnumSource(value = ActorRole.class, names = "CUSTOMER", mode = EnumSource.Mode.EXCLUDE)
    void onlyCustomersCanCreateOrders(ActorRole role) throws Exception {
        Actor caller = actors.saveAndFlush(new Actor(role));
        long before = orders.count();
        create(caller, "wrong-role", request("250.00"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        assertThat(orders.count()).isEqualTo(before);
    }

    @Test
    void missingIdempotencyHeaderIsRejected() throws Exception {
        mvc.perform(post("/api/orders").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issueToken(customer))
                        .contentType(MediaType.APPLICATION_JSON).content(request("250.00")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankIdempotencyKeyIsRejected(String key) throws Exception {
        create(customer, key, request("250.00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    void excessivelyLongIdempotencyKeyIsRejected() throws Exception {
        create(customer, "x".repeat(129), request("250.00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.001", "10000000000.00"})
    void invalidMoneyIsRejectedBeforeInsertingAnOrder(String total) throws Exception {
        long before = orders.count();
        create(customer, "invalid-money", request(total))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fields[0].field").value("total"));
        assertThat(orders.count()).isEqualTo(before);
    }

    @Test
    void invalidDeliveryCoordinatesAreRejected() throws Exception {
        create(customer, "invalid-location", request("250.00").replace("28.6200", "91"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    void missingRequiredBodyFieldsAreRejected() throws Exception {
        create(customer, "missing-fields", "{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    void failedCreationDoesNotConsumeTheKey() throws Exception {
        long before = orders.count();
        String missingRestaurant = request("250.00").replace(restaurantId.toString(), UUID.randomUUID().toString());
        create(customer, "retry-after-failure", missingRestaurant)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.message").value("Restaurant not found"));
        assertThat(orders.count()).isEqualTo(before);

        create(customer, "retry-after-failure", request("250.00")).andExpect(status().isCreated());
        assertThat(orders.count()).isEqualTo(before + 1);
    }

    @Test
    void postRetryReplaysCreationResponseAfterCurrentStatusChanges() throws Exception {
        String first = create(customer, "later-retry", request("250.00"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(json.readTree(first).get("id").asText());
        entityManager.createNativeQuery("UPDATE orders SET status = 'CANCELLED' WHERE id = :id")
                .setParameter("id", id).executeUpdate();
        entityManager.clear();

        create(customer, "later-retry", request("250.00"))
                .andExpect(status().isCreated()).andExpect(content().string(first));
        assertThat(orders.findById(id).orElseThrow().getStatus()).isEqualTo(OrderStatus.CANCELLED);
    }

    private ResultActions create(Actor caller, String key, String body) throws Exception {
        return mvc.perform(post("/api/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issueToken(caller))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String request(String total) {
        return """
                {"restaurant_id":"%s", "total":%s, "delivery":{"lat":28.6200,"lng":77.2100}}
                """.formatted(restaurantId, total);
    }
}
