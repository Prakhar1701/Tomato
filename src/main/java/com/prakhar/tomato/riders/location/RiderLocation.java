package com.prakhar.tomato.riders.location;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RiderLocation(UUID riderId, BigDecimal lat, BigDecimal lng, Instant recordedAt, Instant lastSeenAt) {
}
