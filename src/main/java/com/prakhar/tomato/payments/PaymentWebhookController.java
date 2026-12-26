package com.prakhar.tomato.payments;

import com.prakhar.tomato.common.error.ApiError;
import com.prakhar.tomato.payments.dto.PaymentWebhookRequest;
import com.prakhar.tomato.payments.dto.PaymentWebhookResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Validator;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.util.Comparator;

@RestController
@RequestMapping("/api/payments")
@Tag(name = "Payments", description = "Signed mock-provider payment confirmations")
public class PaymentWebhookController {
    private final PaymentSignatureVerifier signatures;
    private final JsonMapper json;
    private final Validator validator;
    private final PaymentWebhookService payments;

    public PaymentWebhookController(PaymentSignatureVerifier signatures, JsonMapper json,
                                    Validator validator, PaymentWebhookService payments) {
        this.signatures = signatures;
        this.json = json;
        this.validator = validator;
        this.payments = payments;
    }

    @Operation(summary = "Receive a signed payment event", description = "Requires X-Signature, without a JWT. "
            + "The signature is HMAC-SHA256 over timestamp, a dot, and the exact raw body bytes. "
            + "Timestamps must be within the configured tolerance (300 seconds by default). "
            + "Repeated event IDs return 409 without applying payment again. A valid event marks the order paid; "
            + "restaurant acceptance remains a separate status operation.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = PaymentWebhookRequest.class))))
    @SecurityRequirements
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Payment confirmation recorded"),
            @ApiResponse(responseCode = "400", description = "Malformed or invalid payment event",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Missing, invalid or expired signature",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "Order not found",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "409", description = "Replayed event ID or payment amount mismatch",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    @PostMapping(path = "/webhook", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public PaymentWebhookResponse receive(
            @Parameter(required = true, description = "t=<unix seconds>,v1=<hex HMAC-SHA256>")
            @RequestHeader(value = "X-Signature", required = false) String signature,
            @RequestBody byte[] rawBody) {
        signatures.verify(signature, rawBody);
        PaymentWebhookRequest event = decode(rawBody);
        payments.process(event);
        return new PaymentWebhookResponse(true);
    }

    private PaymentWebhookRequest decode(byte[] rawBody) {
        PaymentWebhookRequest event;
        try {
            event = json.readerFor(PaymentWebhookRequest.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readValue(rawBody);
        } catch (JacksonException exception) {
            throw new PaymentWebhookException(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "Malformed payment webhook body");
        }
        if (event == null) {
            throw new PaymentWebhookException(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "Payment webhook body is required");
        }
        var fields = validator.validate(event).stream()
                .map(violation -> new ApiError.FieldViolation(violation.getPropertyPath().toString(), violation.getMessage()))
                .sorted(Comparator.comparing(ApiError.FieldViolation::field))
                .toList();
        if (!fields.isEmpty()) {
            throw new PaymentWebhookException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                    "Request validation failed", fields);
        }
        return event;
    }
}
