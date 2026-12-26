package com.prakhar.tomato.orders;

public class IdempotencyConflictException extends RuntimeException {
    public IdempotencyConflictException() {
        super("Idempotency-Key has already been used with a different request");
    }
}
