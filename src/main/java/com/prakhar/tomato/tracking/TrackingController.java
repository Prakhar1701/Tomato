package com.prakhar.tomato.tracking;

import com.prakhar.tomato.common.error.ApiError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.UUID;

@RestController
@Tag(name = "Order tracking")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class TrackingController {
    private final TrackingService service;

    public TrackingController(TrackingService service) {
        this.service = service;
    }

    @Operation(summary = "Stream live order tracking for the owning customer",
            description = "Send a CUSTOMER bearer token. Each tracking event contains a complete JSON snapshot. "
                    + "eta_seconds is estimated remaining delivery time. The stream ends at delivery, "
                    + "cancellation or token expiry. Reconnect for the current snapshot.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Server-sent events, one tracking snapshot per data frame",
                    content = @Content(mediaType = "text/event-stream", schema = @Schema(implementation = TrackingEvent.class))),
            @ApiResponse(responseCode = "400", description = "Invalid order UUID",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Missing, expired or invalid JWT",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "A customer token is required",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "Order outside the customer's scope",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    @GetMapping(path = "/api/orders/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> track(@PathVariable("id") UUID orderId,
                                            @AuthenticationPrincipal Jwt jwt) throws IOException {
        SseEmitter stream = service.subscribe(orderId, UUID.fromString(jwt.getSubject()), jwt.getExpiresAt());
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .header("Cache-Control", "no-store, no-transform")
                .header("X-Accel-Buffering", "no")
                .body(stream);
    }
}
