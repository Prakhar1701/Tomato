package com.prakhar.tomato.riders.location;

import com.prakhar.tomato.common.error.ApiError;
import com.prakhar.tomato.riders.location.dto.RiderLocationRequest;
import com.prakhar.tomato.riders.location.dto.RiderLocationResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
@Tag(name = "Rider locations", description = "Live GPS ingestion and online presence")
public class RiderLocationController {
    private final RiderLocationService locations;

    public RiderLocationController(RiderLocationService locations) {
        this.locations = locations;
    }

    @Operation(summary = "Update rider location", description = "A RIDER can update only their own location. "
            + "Send pings every five seconds. Online presence expires after 60 seconds without an accepted fresh ping. "
            + "recorded_at is optional: omitted timestamps use server receipt ordering; supplied timestamps reject "
            + "out-of-order or conflicting updates. A duplicate timestamp and identical point does not refresh presence. "
            + "Redis GEO supports latitudes between -85.05112878 and 85.05112878.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Current online location"),
            @ApiResponse(responseCode = "400", description = "Invalid coordinates, UUID or timestamp",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Missing or invalid JWT",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not this rider",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "Rider profile not found",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "409", description = "Stale or conflicting timestamped location",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "503", description = "Location store unavailable",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    @PostMapping(path = "/{id}/location", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public RiderLocationResponse ingest(@PathVariable("id") UUID riderId,
                                        @Valid @RequestBody RiderLocationRequest request) {
        return locations.ingest(riderId, request);
    }

    @Operation(summary = "Get rider presence", description = "The rider or an ADMIN can inspect presence. "
            + "An offline rider returns online=false and location=null. Initial evaluator coordinates are seed data; "
            + "a rider becomes online after the first accepted live ping.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Current rider presence"),
            @ApiResponse(responseCode = "400", description = "Invalid rider UUID",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Missing or invalid JWT",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Caller cannot inspect this rider",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "Rider profile not found",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "503", description = "Location store unavailable",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    @GetMapping(path = "/{id}/location", produces = MediaType.APPLICATION_JSON_VALUE)
    public RiderLocationResponse get(@PathVariable("id") UUID riderId) {
        return locations.get(riderId);
    }
}
