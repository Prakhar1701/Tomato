package com.prakhar.tomato.riders;

public class RiderNotFoundException extends RuntimeException {
    public RiderNotFoundException() {
        super("Rider not found");
    }
}
