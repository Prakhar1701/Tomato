package com.prakhar.tomato.dispatch;

import com.prakhar.tomato.common.error.ApiError;
import com.prakhar.tomato.dispatch.dto.RiderOffersResponse;
import com.prakhar.tomato.orders.dto.OrderResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping(path = "/api/riders/{id}/offers", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Rider offers")
@ApiResponses({
        @ApiResponse(responseCode = "400", description = "Invalid UUID",
                content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "401", description = "Missing or invalid JWT",
                content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "403", description = "Only the rider matching the path ID may call this operation",
                content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "Missing rider or offer outside this rider's scope",
                content = @Content(schema = @Schema(implementation = ApiError.class)))
})
public class RiderOfferController {
    private final RiderOfferService service;

    public RiderOfferController(RiderOfferService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "List the rider's open, unexpired offers")
    @ApiResponse(responseCode = "200", description = "Offers, possibly an empty list")
    public RiderOffersResponse list(@PathVariable("id") UUID riderId) {
        return service.list(riderId);
    }

    @PostMapping("/{offerId}/accept")
    @Operation(summary = "Accept a rider offer", description = "No request body. Accept within 30 seconds. "
            + "A successful assignment leaves the order READY until the rider picks it up.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Assigned order"),
            @ApiResponse(responseCode = "409", description = "Expired or closed offer, offline rider or capacity conflict",
                    content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "503", description = "Location store unavailable",
                    content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public OrderResponse accept(@PathVariable("id") UUID riderId, @PathVariable("offerId") UUID offerId) {
        return service.accept(riderId, offerId);
    }
}
