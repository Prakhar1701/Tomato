package com.prakhar.tomato.riders.location;

import org.springframework.http.HttpStatus;

public class RiderLocationException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public RiderLocationException(HttpStatus status, String code, String message) {
        this(status, code, message, null);
    }

    public RiderLocationException(HttpStatus status, String code, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
