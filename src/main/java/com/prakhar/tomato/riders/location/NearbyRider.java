package com.prakhar.tomato.riders.location;

import java.time.Instant;
import java.util.UUID;

public record NearbyRider(UUID id, double distanceMeters, Instant lastSeenAt) {
}
