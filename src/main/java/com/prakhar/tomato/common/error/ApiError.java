package com.prakhar.tomato.common.error;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.UUID;

public record ApiError(ErrorBody error) {
    public record ErrorBody(String code, String message,
                            List<FieldViolation> fields,
                            @JsonProperty("request_id") String requestId) {
    }

    public record FieldViolation(String field, String message) {
    }

    public static ApiError of(String code, String message) {
        return of(code, message, List.of());
    }

    public static ApiError of(String code, String message,
                              List<FieldViolation> fields) {
        return new ApiError(new ErrorBody(code, message,
                List.copyOf(fields), UUID.randomUUID().toString()));
    }

    public static ApiError unauthorized() {
        return of("UNAUTHORIZED", "Authentication is required or the token is invalid");
    }

    public static ApiError forbidden() {
        return of("FORBIDDEN", "You do not have permission to access this resource");
    }
}
