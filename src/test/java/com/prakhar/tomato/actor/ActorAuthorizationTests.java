package com.prakhar.tomato.actor;

import com.prakhar.tomato.security.JwtService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ActorAuthorizationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ActorRepository actorRepository;

    @Autowired
    private JwtService jwtService;

    @ParameterizedTest
    @EnumSource(ActorRole.class)
    void actorCanReadTheirOwnIdentity(ActorRole role) throws Exception {
        Actor actor = saveActor(role);

        readActor(actor.getId(), actor)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id")
                        .value(actor.getId().toString()))
                .andExpect(jsonPath("$.role")
                        .value(role.name()))
                .andExpect(jsonPath("$.createdAt").exists());
    }

    @ParameterizedTest
    @EnumSource(
            value = ActorRole.class,
            names = "ADMIN",
            mode = EnumSource.Mode.EXCLUDE
    )
    void nonAdminCannotReadAnotherActor(ActorRole role)
            throws Exception {
        Actor caller = saveActor(role);
        Actor anotherActor = saveActor(role);

        readActor(anotherActor.getId(), caller)
                .andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @EnumSource(ActorRole.class)
    void adminCanReadActorsOfEveryRole(ActorRole targetRole)
            throws Exception {
        Actor admin = saveActor(ActorRole.ADMIN);
        Actor target = saveActor(targetRole);

        readActor(target.getId(), admin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id")
                        .value(target.getId().toString()))
                .andExpect(jsonPath("$.role")
                        .value(targetRole.name()));
    }

    @Test
    void requestWithoutTokenIsRejected() throws Exception {
        Actor target = saveActor(ActorRole.CUSTOMER);

        mockMvc.perform(get("/api/actors/{actorId}", target.getId()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminGetsNotFoundForMissingActor() throws Exception {
        Actor admin = saveActor(ActorRole.ADMIN);

        readActor(UUID.randomUUID(), admin)
                .andExpect(status().isNotFound());
    }

    @Test
    void nonOwnerIsDeniedBeforeMissingActorLookup() throws Exception {
        Actor customer = saveActor(ActorRole.CUSTOMER);

        readActor(UUID.randomUUID(), customer)
                .andExpect(status().isForbidden());
    }

    private Actor saveActor(ActorRole role) {
        return actorRepository.saveAndFlush(new Actor(role));
    }

    private ResultActions readActor(UUID actorId, Actor caller)
            throws Exception {
        return mockMvc.perform(
                get("/api/actors/{actorId}", actorId)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                "Bearer " + jwtService.issueToken(caller)
                        )
        );
    }
}
