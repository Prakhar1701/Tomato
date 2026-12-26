package com.prakhar.tomato.riders.location.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;

public record RiderLocationRequest(
        @NotNull @DecimalMin("-85.05112878") @DecimalMax("85.05112878") BigDecimal lat,
        @NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal lng,
        @JsonProperty("recorded_at")
        @Schema(description = "Optional ISO-8601 GPS timestamp. Validated at millisecond precision against Redis time.")
        Instant recordedAt
) {
}
