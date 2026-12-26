package com.prakhar.tomato.eval.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record EvalActorsRequest(
        @NotNull @Min(0) Integer riders,
        @NotNull @Min(0) Integer restaurants,
        @NotNull @Min(0) Integer customers,
        @NotNull @Valid Near near,
        @JsonProperty("rider_capacity") @NotNull @Min(1) Integer riderCapacity
) {
    public record Near(
            @NotNull @DecimalMin("-90") @DecimalMax("90") BigDecimal lat,
            @NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal lng
    ) {
    }
}
