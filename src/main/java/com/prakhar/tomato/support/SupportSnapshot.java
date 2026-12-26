package com.prakhar.tomato.support;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.prakhar.tomato.orders.OrderStatus;
import com.prakhar.tomato.riders.location.dto.RiderLocationResponse;
import com.prakhar.tomato.tracking.TrackingEvent;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record SupportSnapshot(
        UUID id,
        OrderStatus status,
        BigDecimal total,
        boolean paid,
        @JsonProperty("rider_id") UUID riderId,
        @JsonProperty("status_changed_at") Instant statusChangedAt,
        @JsonProperty("observed_at") Instant observedAt,
        @JsonProperty("live_offer") boolean liveOffer,
        @JsonProperty("expired_offers") int expiredOffers,
        @JsonProperty("location_status") TrackingEvent.LocationStatus locationStatus,
        RiderLocationResponse.Location location
) {
}
