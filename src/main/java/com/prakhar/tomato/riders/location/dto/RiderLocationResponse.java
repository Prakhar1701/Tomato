package com.prakhar.tomato.riders.location.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.prakhar.tomato.riders.location.RiderLocation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RiderLocationResponse(UUID id, boolean online, Location location) {
    public static RiderLocationResponse online(RiderLocation snapshot) {
        return new RiderLocationResponse(snapshot.riderId(), true,
                new Location(snapshot.lat(), snapshot.lng(), snapshot.recordedAt(), snapshot.lastSeenAt()));
    }

    public static RiderLocationResponse offline(UUID riderId) {
        return new RiderLocationResponse(riderId, false, null);
    }

    public record Location(BigDecimal lat, BigDecimal lng,
                           @JsonProperty("recorded_at") Instant recordedAt,
                           @JsonProperty("last_seen_at") Instant lastSeenAt) {
    }
}
