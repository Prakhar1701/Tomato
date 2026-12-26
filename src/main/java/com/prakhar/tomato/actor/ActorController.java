package com.prakhar.tomato.actor;

import com.prakhar.tomato.actor.dto.ActorResponse;
import com.prakhar.tomato.common.error.ApiError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/actors")
@Tag(name = "Actors", description = "Actor identities and ownership checks")
public class ActorController {
    private final ActorService actorService;

    public ActorController(ActorService actorService) {
        this.actorService = actorService;
    }

    @Operation(summary = "Get an actor", description = "Actors can read their own identity. ADMIN can read any actor.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Actor identity"),
            @ApiResponse(responseCode = "400", description = "Invalid actor UUID",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Missing, invalid or expired JWT",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Caller does not own this actor and is not ADMIN",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "Actor not found after authorization succeeds",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    @GetMapping("/{actorId}")
    public ActorResponse getActor(@PathVariable UUID actorId) {
        return actorService.getActor(actorId);
    }
}
