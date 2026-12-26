package com.prakhar.tomato.orders;

public class OrderStateConflictException extends RuntimeException {
    private final String code;

    public OrderStateConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
