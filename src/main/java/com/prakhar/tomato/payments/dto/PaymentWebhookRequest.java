package com.prakhar.tomato.payments.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.util.UUID;

public record PaymentWebhookRequest(
        @NotBlank @Size(max = 128) String id,
        @NotNull @Pattern(regexp = "payment\\.succeeded") String type,
        @NotNull @Valid Data data
) {
    public record Data(
            @JsonProperty("order_id") @NotNull UUID orderId,
            @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount
    ) {
    }
}
