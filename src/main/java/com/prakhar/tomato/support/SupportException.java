package com.prakhar.tomato.support;

import org.springframework.http.HttpStatus;

public class SupportException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public SupportException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static SupportException invalidToolResponse() {
        return new SupportException(HttpStatus.BAD_GATEWAY, "SUPPORT_AI_INVALID_RESPONSE",
                "The AI provider did not return a valid support tool call");
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
