package com.prakhar.tomato.riders.location;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRepository;
import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.riders.RiderProfileRepository;
import com.prakhar.tomato.riders.RiderService;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.admin-bootstrap.enabled=false")
@AutoConfigureMockMvc
@Transactional
class RiderLocationEndpointTests extends LocationTestSupport {
    private static final String BODY = "{\"lat\":28.6139,\"lng\":77.2090}";
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ActorRepository actors;
    @Autowired
    private RiderService riders;
    @Autowired
    private RiderProfileRepository profiles;
    @Autowired
    private JwtService tokens;
    @Autowired
    private EntityManager entityManager;
    private Actor rider;
    private Actor admin;

    @BeforeEach
    void actors() {
        rider = actor(ActorRole.RIDER);
        admin = actor(ActorRole.ADMIN);
        riders.createProfile(rider, 2, 28.6, 77.2);
        entityManager.flush();
    }

    @Test
    void ownPingReturnsLiveLocationWithoutUpdatingPostgresSeed() throws Exception {
        send(rider, rider.getId(), BODY).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(rider.getId().toString()))
                .andExpect(jsonPath("$.online").value(true))
                .andExpect(jsonPath("$.location.lat").value(28.6139))
                .andExpect(jsonPath("$.location.lng").value(77.2090))
                .andExpect(jsonPath("$.location.recorded_at").isString())
                .andExpect(jsonPath("$.location.last_seen_at").isString());
        var profile = profiles.findById(rider.getId()).orElseThrow();
        assertThat(profile.getInitialLatitude()).isEqualTo(28.6);
        assertThat(profile.getInitialLongitude()).isEqualTo(77.2);
    }

    @Test
    void firstPingMakesRiderOnlineAndSixtySecondsOfSilenceMakesThemOffline() throws Exception {
        read(rider, rider.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.online").value(false));
        send(rider, rider.getId(), BODY).andExpect(status().isOk());
        read(rider, rider.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.online").value(true));
        age(rider.getId(), 60_000);
        read(rider, rider.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.online").value(false))
                .andExpect(jsonPath("$.location").isEmpty());
    }

    @ParameterizedTest
    @EnumSource(value = ActorRole.class, names = {"CUSTOMER", "RESTAURANT", "ADMIN"})
    void otherRolesCannotWriteRiderLocations(ActorRole role) throws Exception {
        send(actor(role), rider.getId(), BODY).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    void anotherRiderCannotWriteOrReadTheLocation() throws Exception {
        Actor other = actor(ActorRole.RIDER);
        send(other, rider.getId(), BODY).andExpect(status().isForbidden());
        read(other, rider.getId()).andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @EnumSource(value = ActorRole.class, names = {"CUSTOMER", "RESTAURANT"})
    void customerAndRestaurantCannotInspectRiderPresenceDirectly(ActorRole role) throws Exception {
        read(actor(role), rider.getId()).andExpect(status().isForbidden());
    }

    @Test
    void adminCanReadPresence() throws Exception {
        read(admin, rider.getId()).andExpect(status().isOk());
    }

    @Test
    void ownMissingProfileReturnsConsistentNotFound() throws Exception {
        Actor missing = actor(ActorRole.RIDER);
        send(missing, missing.getId(), BODY).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
                .andExpect(header().exists("X-Request-Id"));
        read(admin, UUID.randomUUID()).andExpect(status().isNotFound());
    }

    @Test
    void anonymousAndInvalidJwtAreRejected() throws Exception {
        mvc.perform(post("/api/riders/{id}/location", rider.getId()).contentType(MediaType.APPLICATION_JSON)
                .content(BODY)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/riders/{id}/location", rider.getId())
                .header("Authorization", "Bearer invalid.jwt.value")).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"lat\":null,\"lng\":77}", "{\"lat\":86,\"lng\":77}",
            "{\"lat\":-86,\"lng\":77}", "{\"lat\":28,\"lng\":181}", "{\"lat\":28,\"lng\":-181}"})
    void invalidCoordinatesReturnFieldErrors(String body) throws Exception {
        send(rider, rider.getId(), body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fields").isNotEmpty());
    }

    @Test
    void invalidUuidAndMalformedTimestampReturnBadRequest() throws Exception {
        mvc.perform(post("/api/riders/not-a-uuid/location").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + tokens.issueToken(rider)).content(BODY))
                .andExpect(status().isBadRequest());
        send(rider, rider.getId(), "{\"lat\":28,\"lng\":77,\"recorded_at\":\"bad-date\"}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void timestampRulesAreExposedAsConsistentApiErrors() throws Exception {
        String now = java.time.Instant.ofEpochMilli(serverNow() - 1000).toString();
        String first = "{\"lat\":28.6139,\"lng\":77.2090,\"recorded_at\":\"" + now + "\"}";
        send(rider, rider.getId(), first).andExpect(status().isOk());
        send(rider, rider.getId(), first).andExpect(status().isOk());
        send(rider, rider.getId(), first.replace("28.6139", "28.62"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("LOCATION_TIMESTAMP_CONFLICT"));
        String old = java.time.Instant.ofEpochMilli(serverNow() - 600_000).toString();
        send(rider, rider.getId(), first.replace(now, old)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_LOCATION_TIMESTAMP"));
    }

    @Test
    void redisFailuresUseTheConsistentServiceUnavailableEnvelope() throws Exception {
        redis.opsForValue().set(properties.geoKey(), "wrong-type");
        send(rider, rider.getId(), BODY).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("LOCATION_STORE_UNAVAILABLE"))
                .andExpect(jsonPath("$.error.message").value("Rider location store is unavailable"))
                .andExpect(jsonPath("$.error.request_id").isString())
                .andExpect(header().exists("X-Request-Id"));
        assertThat(redis.opsForHash().hasKey(properties.positionsKey(), rider.getId().toString())).isFalse();
        assertThat(redis.opsForZSet().score(properties.lastSeenKey(), rider.getId().toString())).isNull();
    }

    @Test
    void docsExposeTheExactRequiredLocationPathAndSchema() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/riders/{id}/location'].post").exists())
                .andExpect(jsonPath("$.components.schemas.RiderLocationRequest.properties.lat").exists())
                .andExpect(jsonPath("$.components.schemas.RiderLocationRequest.properties.lng").exists())
                .andExpect(jsonPath("$.components.schemas.RiderLocationRequest.properties.recorded_at").exists());
    }

    private Actor actor(ActorRole role) {
        return actors.save(new Actor(role));
    }

    private ResultActions send(Actor caller, UUID id, String body) throws Exception {
        return mvc.perform(post("/api/riders/{id}/location", id).contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + tokens.issueToken(caller)).content(body));
    }

    private ResultActions read(Actor caller, UUID id) throws Exception {
        return mvc.perform(get("/api/riders/{id}/location", id)
                .header("Authorization", "Bearer " + tokens.issueToken(caller)));
    }
}
