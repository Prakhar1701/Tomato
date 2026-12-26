package com.prakhar.tomato.payments;

import com.prakhar.tomato.common.error.ApiError;
import org.springframework.http.HttpStatus;

import java.util.List;

public class PaymentWebhookException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final List<ApiError.FieldViolation> fields;

    public PaymentWebhookException(HttpStatus status, String code, String message) {
        this(status, code, message, List.of());
    }

    public PaymentWebhookException(HttpStatus status, String code, String message,
                                   List<ApiError.FieldViolation> fields) {
        super(message);
        this.status = status;
        this.code = code;
        this.fields = List.copyOf(fields);
    }

    public static PaymentWebhookException invalidSignature() {
        return new PaymentWebhookException(HttpStatus.UNAUTHORIZED, "INVALID_WEBHOOK_SIGNATURE",
                "Invalid or expired payment webhook signature");
    }

    public static PaymentWebhookException replay() {
        return new PaymentWebhookException(HttpStatus.CONFLICT, "PAYMENT_EVENT_REPLAY",
                "Payment event has already been processed");
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public List<ApiError.FieldViolation> getFields() {
        return fields;
    }
}
