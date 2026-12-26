package com.prakhar.tomato.eval;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRepository;
import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.eval.dto.EvalActorsResponse;
import com.prakhar.tomato.restaurants.RestaurantProfileRepository;
import com.prakhar.tomato.restaurants.RestaurantService;
import com.prakhar.tomato.riders.RiderProfileRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "EVAL_ENABLED=true")
@AutoConfigureMockMvc
@Transactional
class EvalActorsEndpointTests {
    @Autowired
    private MockMvc mvc;
    @Autowired
    private JsonMapper jsonMapper;
    @Autowired
    private JwtDecoder jwtDecoder;
    @Autowired
    private ActorRepository actors;
    @Autowired
    private RiderProfileRepository riderProfiles;
    @Autowired
    private RestaurantProfileRepository restaurantProfiles;
    @PersistenceContext
    private EntityManager entityManager;
    @MockitoSpyBean
    private RestaurantService restaurants;

    @Test
    void returnsExactContractWithoutAuthentication() throws Exception {
        MvcResult result = create(2, 1, 2, 2);
        Map<?, ?> root = jsonMapper.readValue(result.getResponse().getContentAsString(), Map.class);
        assertFields(root, "riders", "restaurants", "customers");
        for (Object rider : (List<?>) root.get("riders")) {
            assertFields(rider, "id", "token", "capacity");
        }
        for (String group : List.of("restaurants", "customers")) {
            for (Object actor : (List<?>) root.get(group)) {
                assertFields(actor, "id", "token");
            }
        }

        EvalActorsResponse response = read(result);
        assertThat(response.riders()).hasSize(2);
        assertThat(response.restaurants()).hasSize(1);
        assertThat(response.customers()).hasSize(2);
        Set<UUID> ids = new HashSet<>();
        for (var rider : response.riders()) {
            assertThat(ids.add(rider.id())).isTrue();
            assertThat(rider.capacity()).isEqualTo(2);
            assertToken(rider.id(), rider.token(), ActorRole.RIDER);
        }
        for (var restaurant : response.restaurants()) {
            assertThat(ids.add(restaurant.id())).isTrue();
            assertToken(restaurant.id(), restaurant.token(), ActorRole.RESTAURANT);
        }
        for (var customer : response.customers()) {
            assertThat(ids.add(customer.id())).isTrue();
            assertToken(customer.id(), customer.token(), ActorRole.CUSTOMER);
        }
    }

    @Test
    void persistsProfilesWithMatchingActorIdsAndCoordinates() throws Exception {
        EvalActorsResponse response = read(create(1, 1, 1, 3));
        entityManager.flush();
        entityManager.clear();

        var rider = riderProfiles.findById(response.riders().getFirst().id()).orElseThrow();
        assertThat(rider.getActorId()).isEqualTo(response.riders().getFirst().id());
        assertThat(rider.getCapacity()).isEqualTo(3);
        assertThat(rider.getInitialLatitude()).isEqualTo(28.6139);
        assertThat(rider.getInitialLongitude()).isEqualTo(77.2090);
        assertThat(actors.findById(rider.getActorId()).orElseThrow().getRole()).isEqualTo(ActorRole.RIDER);

        var restaurant = restaurantProfiles.findById(response.restaurants().getFirst().id()).orElseThrow();
        assertThat(restaurant.getLatitude()).isEqualTo(28.6139);
        assertThat(restaurant.getLongitude()).isEqualTo(77.2090);
        assertThat(actors.findById(restaurant.getActorId()).orElseThrow().getRole()).isEqualTo(ActorRole.RESTAURANT);
        assertThat(actors.findById(response.customers().getFirst().id()).orElseThrow().getRole()).isEqualTo(ActorRole.CUSTOMER);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void usesRequestedRiderCapacity(int capacity) throws Exception {
        EvalActorsResponse response = read(create(1, 0, 0, capacity));
        assertThat(response.riders().getFirst().capacity()).isEqualTo(capacity);
        assertThat(riderProfiles.findById(response.riders().getFirst().id()).orElseThrow().getCapacity())
                .isEqualTo(capacity);
    }

    @Test
    void acceptsZeroCountsWithoutCreatingActors() throws Exception {
        long before = actors.count();
        EvalActorsResponse response = read(create(0, 0, 0, 2));
        assertThat(response.riders()).isEmpty();
        assertThat(response.restaurants()).isEmpty();
        assertThat(response.customers()).isEmpty();
        assertThat(actors.count()).isEqualTo(before);
    }

    @Test
    void repeatedCallsCreateDifferentActors() throws Exception {
        UUID first = read(create(1, 0, 0, 2)).riders().getFirst().id();
        UUID second = read(create(1, 0, 0, 2)).riders().getFirst().id();
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void rejectsInvalidRequestsBeforeCreatingActors() throws Exception {
        long before = actors.count();
        mvc.perform(post("/api/eval/actors").contentType(MediaType.APPLICATION_JSON)
                        .content(request(-1, 1, 1, 0)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        assertThat(actors.count()).isEqualTo(before);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void rollsBackAllActorsAndProfilesIfOneProfileFails() throws Exception {
        long actorCount = actors.count();
        long riderCount = riderProfiles.count();
        long restaurantCount = restaurantProfiles.count();
        doThrow(new IllegalStateException("simulated profile failure"))
                .when(restaurants).createProfile(any(Actor.class), anyDouble(), anyDouble());

        mvc.perform(post("/api/eval/actors").contentType(MediaType.APPLICATION_JSON)
                        .content(request(1, 1, 1, 2)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"));

        assertThat(actors.count()).isEqualTo(actorCount);
        assertThat(riderProfiles.count()).isEqualTo(riderCount);
        assertThat(restaurantProfiles.count()).isEqualTo(restaurantCount);
    }

    @Test
    void otherEndpointsStillRequireAuthentication() throws Exception {
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
    }

    private MvcResult create(int riders, int restaurants, int customers, int capacity) throws Exception {
        return mvc.perform(post("/api/eval/actors").contentType(MediaType.APPLICATION_JSON)
                        .content(request(riders, restaurants, customers, capacity)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn();
    }

    private String request(int riders, int restaurants, int customers, int capacity) {
        return """
                {"riders":%d,"restaurants":%d,"customers":%d,
                 "near":{"lat":28.6139,"lng":77.2090},"rider_capacity":%d}
                """.formatted(riders, restaurants, customers, capacity);
    }

    private EvalActorsResponse read(MvcResult result) {
        return jsonMapper.readValue(result.getResponse().getContentAsByteArray(), EvalActorsResponse.class);
    }

    private void assertFields(Object value, String... expected) {
        Map<?, ?> object = (Map<?, ?>) value;
        Set<Object> keys = new HashSet<>(object.keySet());
        assertThat(keys).containsExactlyInAnyOrder((Object[]) expected);
    }

    private void assertToken(UUID id, String token, ActorRole role) throws Exception {
        var jwt = jwtDecoder.decode(token);
        assertThat(jwt.getSubject()).isEqualTo(id.toString());
        assertThat(jwt.getClaimAsString("role")).isEqualTo(role.name());
        mvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.role").value(role.name()));
    }
}
