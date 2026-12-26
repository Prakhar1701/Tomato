package com.prakhar.tomato.actor.dto;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRole;

import java.time.Instant;
import java.util.UUID;

public record ActorResponse(
        UUID id,
        ActorRole role,
        Instant createdAt
) {
    public static ActorResponse from(Actor actor) {
        return new ActorResponse(
                actor.getId(),
                actor.getRole(),
                actor.getCreatedAt()
        );
    }
}
