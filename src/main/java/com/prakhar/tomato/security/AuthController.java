package com.prakhar.tomato.security;

import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.common.error.ApiError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Authentication", description = "Inspect the authenticated actor")
public class AuthController {
    @Operation(summary = "Get the current actor", description = "Returns the actor ID and role from the validated JWT.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Current actor"),
            @ApiResponse(responseCode = "401", description = "Missing, invalid or expired JWT",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    @GetMapping("/me")
    public CurrentActorResponse me(@AuthenticationPrincipal Jwt jwt) {
        return new CurrentActorResponse(
                UUID.fromString(jwt.getSubject()),
                ActorRole.valueOf(jwt.getClaimAsString("role")));
    }

    public record CurrentActorResponse(UUID id, ActorRole role) {
    }
}
