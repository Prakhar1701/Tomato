package com.prakhar.tomato.actor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "app.admin-bootstrap.enabled=false")
@Transactional
class AdminBootstrapServiceTests {
    @Autowired
    private AdminBootstrapService admins;
    @Autowired
    private ActorRepository actors;
    @Autowired
    private JwtDecoder decoder;

    @Test
    void createsAdminAndIssuesValidToken() {
        long before = actors.count();

        var credentials = admins.issueCredentials(null);

        actors.flush();
        assertThat(actors.count()).isEqualTo(before + 1);
        assertThat(actors.findById(credentials.id()).orElseThrow().getRole())
                .isEqualTo(ActorRole.ADMIN);
        var jwt = decoder.decode(credentials.token());
        assertThat(jwt.getSubject()).isEqualTo(credentials.id().toString());
        assertThat(jwt.getClaimAsString("role")).isEqualTo("ADMIN");
    }

    @Test
    void existingAdminGetsTokenWithoutCreatingAnotherActor() {
        Actor existing = actors.saveAndFlush(new Actor(ActorRole.ADMIN));
        long before = actors.count();

        var credentials = admins.issueCredentials(existing.getId());

        assertThat(credentials.id()).isEqualTo(existing.getId());
        assertThat(actors.count()).isEqualTo(before);
        assertThat(decoder.decode(credentials.token()).getClaimAsString("role"))
                .isEqualTo("ADMIN");
    }

    @ParameterizedTest
    @EnumSource(value = ActorRole.class, names = "ADMIN", mode = EnumSource.Mode.EXCLUDE)
    void neverPromotesAnExistingNonAdmin(ActorRole role) {
        Actor existing = actors.saveAndFlush(new Actor(role));
        long before = actors.count();

        assertThatThrownBy(() -> admins.issueCredentials(existing.getId()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Actor must already have the ADMIN role");

        assertThat(actors.count()).isEqualTo(before);
        assertThat(actors.findById(existing.getId()).orElseThrow().getRole()).isEqualTo(role);
    }

    @Test
    void missingAdminIdDoesNotCreateAnActor() {
        long before = actors.count();

        assertThatThrownBy(() -> admins.issueCredentials(UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Admin actor not found");

        assertThat(actors.count()).isEqualTo(before);
    }
}
