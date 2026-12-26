package com.prakhar.tomato.security;

import com.prakhar.tomato.actor.ActorRole;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    @GetMapping("/me")
    public CurrentActorResponse me(
            @AuthenticationPrincipal Jwt jwt
    ) {
        return new CurrentActorResponse(
                UUID.fromString(jwt.getSubject()),
                ActorRole.valueOf(jwt.getClaimAsString("role"))
        );
    }

    public record CurrentActorResponse(
            UUID id,
            ActorRole role
    ) {
    }
}
