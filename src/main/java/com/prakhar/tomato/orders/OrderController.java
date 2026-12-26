package com.prakhar.tomato.orders;

import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.common.error.ApiError;
import com.prakhar.tomato.orders.dto.CreateOrderRequest;
import com.prakhar.tomato.orders.dto.CreateOrderResponse;
import com.prakhar.tomato.orders.dto.OrderResponse;
import com.prakhar.tomato.orders.dto.UpdateOrderStatusRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Orders", description = "Order creation, retrieval and status transitions")
public class OrderController {
    private final OrderService orders;

    public OrderController(OrderService orders) {
        this.orders = orders;
    }

    @Operation(summary = "Get an order", description = "Returns the current stored status and total. "
            + "A CUSTOMER can read their own orders; a RESTAURANT can read orders placed with that restaurant; "
            + "ADMIN can read any order. Missing orders and orders outside the caller's scope return the same 404. "
            + "Rider reads require assignment support, which is a later checkpoint.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Current order state"),
            @ApiResponse(responseCode = "400", description = "Invalid order UUID",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Missing, invalid or expired JWT",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Caller role is not permitted to read orders",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "Order not found in the caller's permitted scope",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public OrderResponse get(@PathVariable("id") UUID orderId, @AuthenticationPrincipal Jwt jwt) {
        return orders.get(orderId, UUID.fromString(jwt.getSubject()),
                ActorRole.valueOf(jwt.getClaimAsString("role")));
    }

    @Operation(summary = "Update order status", description = "The owning restaurant requests ACCEPTED or READY. "
            + "The assigned rider requests PICKED_UP or DELIVERED. Customers may cancel PLACED or ACCEPTED orders; "
            + "the order's restaurant and ADMIN may cancel through READY. Cancellation is rejected after pickup. "
            + "Acceptance requires stored payment confirmation. Authorized repeats of the current status are no-ops. "
            + "A new READY transition stores a durable dispatch job in the same transaction.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Updated order, or an authorized no-op retry"),
            @ApiResponse(responseCode = "400", description = "Invalid UUID, unknown status, missing status or malformed JSON",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Missing, invalid or expired JWT",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Role cannot request this target status",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "Order not found within the caller's ownership or assignment scope",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "409", description = "Illegal transition, cancellation restriction or missing prerequisite",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    @PostMapping(path = "/{id}/status", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public OrderResponse updateStatus(@PathVariable("id") UUID orderId, @AuthenticationPrincipal Jwt jwt,
                                      @Valid @RequestBody UpdateOrderStatusRequest request) {
        return orders.updateStatus(orderId, UUID.fromString(jwt.getSubject()),
                ActorRole.valueOf(jwt.getClaimAsString("role")), request.status());
    }

    @Operation(summary = "Create an order", description = "Requires a CUSTOMER JWT and an Idempotency-Key header "
            + "of 1 to 128 characters. The customer ID comes from the JWT. The same customer/key and equivalent "
            + "request replay the original 201 creation response; different request data returns 409. "
            + "New orders start at PLACED. total is the mock checkout amount, with at most two decimal places.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Created order, or replay of its original creation response"),
            @ApiResponse(responseCode = "400", description = "Missing or invalid header, malformed JSON, or invalid request",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Missing, invalid or expired JWT",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not a customer",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "Customer actor or restaurant not found",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "409", description = "Idempotency-Key was already used with different request data",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public CreateOrderResponse create(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        return orders.create(UUID.fromString(jwt.getSubject()), idempotencyKey, request);
    }
}
