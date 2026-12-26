package com.prakhar.tomato.support;

import com.prakhar.tomato.common.error.ApiError;
import com.prakhar.tomato.support.dto.SupportAskRequest;
import com.prakhar.tomato.support.dto.SupportAskResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@Tag(name = "Support")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SupportController {
    private final SupportService support;

    public SupportController(SupportService support) {
        this.support = support;
    }

    @Operation(summary = "Ask about your order's whereabouts or delay",
            description = "Requires the owning CUSTOMER JWT. A cloud model chooses a read-only support tool. "
                    + "The backend executes it against real order and rider data and formats the verified facts. "
                    + "The response includes the tool call, an ops reason, stage age and the tracking URL. "
                    + "Lateness is UNKNOWN because no promised delivery deadline is stored.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Answer grounded in an authorized order snapshot"),
            @ApiResponse(responseCode = "400", description = "Invalid request or unsupported question",
                    content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Missing, invalid or expired JWT",
                    content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Customer role required",
                    content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "Order missing or outside the customer's scope",
                    content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "502", description = "Provider returned an invalid tool call",
                    content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "503", description = "Provider unconfigured, unavailable or quota exhausted",
                    content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "504", description = "Provider response timed out",
                    content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    @PostMapping(path = "/api/support/ask", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public SupportAskResponse ask(@Valid @RequestBody SupportAskRequest request,
                                  @AuthenticationPrincipal Jwt jwt) {
        return support.ask(request.orderId(), UUID.fromString(jwt.getSubject()), request.question());
    }
}
