package com.prakhar.tomato.security;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRepository;
import com.prakhar.tomato.actor.ActorRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.spec.SecretKeySpec;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class JwtServiceTests {

    @Autowired
    private ActorRepository actorRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private JwtProperties properties;

    @ParameterizedTest
    @EnumSource(ActorRole.class)
    void issuesVerifiableTokenForEachRole(ActorRole role) {
        Actor actor = actorRepository.saveAndFlush(new Actor(role));

        String token = jwtService.issueToken(actor);
        Jwt decoded = jwtDecoder.decode(token);

        assertThat(decoded.getSubject())
                .isEqualTo(actor.getId().toString());
        assertThat(decoded.getClaimAsString("role"))
                .isEqualTo(role.name());
        assertThat(decoded.getIssuer().toString())
                .isEqualTo(properties.issuer());
        assertThat(decoded.getAudience())
                .contains(properties.audience());
        assertThat(decoded.getExpiresAt())
                .isAfter(Instant.now());
    }

    @Test
    void rejectsExpiredToken() {
        String token = sign(
                jwtEncoder,
                claims(
                        properties.issuer(),
                        properties.audience(),
                        Instant.now().minusSeconds(300)
                )
        );

        assertRejected(token);
    }

    @Test
    void rejectsWrongIssuer() {
        String token = sign(
                jwtEncoder,
                claims(
                        "https://other.local",
                        properties.audience(),
                        Instant.now().plusSeconds(3600)
                )
        );

        assertRejected(token);
    }

    @Test
    void rejectsWrongAudience() {
        String token = sign(
                jwtEncoder,
                claims(
                        properties.issuer(),
                        "another-api",
                        Instant.now().plusSeconds(3600)
                )
        );

        assertRejected(token);
    }

    @Test
    void rejectsTokenSignedWithAnotherKey() {
        byte[] otherKeyBytes = new byte[32];
        new SecureRandom().nextBytes(otherKeyBytes);

        JwtEncoder otherEncoder = NimbusJwtEncoder.withSecretKey(
                new SecretKeySpec(otherKeyBytes, "HmacSHA256")
        ).build();

        String token = sign(
                otherEncoder,
                claims(
                        properties.issuer(),
                        properties.audience(),
                        Instant.now().plusSeconds(3600)
                )
        );

        assertRejected(token);
    }

    private JwtClaimsSet claims(
            String issuer,
            String audience,
            Instant expiresAt
    ) {
        return JwtClaimsSet.builder()
                .issuer(issuer)
                .audience(List.of(audience))
                .subject(UUID.randomUUID().toString())
                .issuedAt(Instant.now().minusSeconds(600))
                .expiresAt(expiresAt)
                .claim("role", ActorRole.CUSTOMER.name())
                .build();
    }

    private String sign(JwtEncoder encoder, JwtClaimsSet claims) {
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256)
                .type("JWT")
                .build();

        return encoder.encode(
                JwtEncoderParameters.from(header, claims)
        ).getTokenValue();
    }

    private void assertRejected(String token) {
        assertThatThrownBy(() -> jwtDecoder.decode(token))
                .isInstanceOf(JwtException.class);
    }
}