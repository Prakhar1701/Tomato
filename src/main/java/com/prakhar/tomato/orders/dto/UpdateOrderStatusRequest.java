package com.prakhar.tomato.orders.dto;

import com.prakhar.tomato.orders.OrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

public record UpdateOrderStatusRequest(
        @NotNull @Schema(description = "Requested target status. Role, ownership and transition rules are enforced.",
                example = "READY") OrderStatus status
) {
}
