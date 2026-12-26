package com.prakhar.tomato.dispatch;

import org.springframework.http.HttpStatus;

public class OfferException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    private OfferException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static OfferException missing() {
        return new OfferException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Offer not found");
    }

    static OfferException conflict(String code, String message) {
        return new OfferException(HttpStatus.CONFLICT, code, message);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
