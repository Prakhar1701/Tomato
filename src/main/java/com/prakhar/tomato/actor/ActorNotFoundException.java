package com.prakhar.tomato.actor;

public class ActorNotFoundException extends RuntimeException {
    public ActorNotFoundException() {
        super("Actor not found");
    }
}
