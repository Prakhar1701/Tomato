package com.prakhar.tomato.orders.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

public record CreateOrderRequest(
        @JsonProperty("restaurant_id") @NotNull UUID restaurantId,
        @Schema(description = "Mock checkout amount in major currency units, with at most two decimal places.",
                example = "250.00")
        @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal total,
        @NotNull @Valid Delivery delivery
) {
    public record Delivery(
            @NotNull @DecimalMin("-90") @DecimalMax("90") BigDecimal lat,
            @NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal lng
    ) {
    }
}
