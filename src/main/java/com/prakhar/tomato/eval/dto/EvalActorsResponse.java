package com.prakhar.tomato.eval.dto;

import java.util.List;
import java.util.UUID;

public record EvalActorsResponse(
        List<RiderActor> riders,
        List<ActorToken> restaurants,
        List<ActorToken> customers
) {
    public EvalActorsResponse {
        riders = List.copyOf(riders);
        restaurants = List.copyOf(restaurants);
        customers = List.copyOf(customers);
    }

    public record RiderActor(UUID id, String token, int capacity) {
    }

    public record ActorToken(UUID id, String token) {
    }
}
