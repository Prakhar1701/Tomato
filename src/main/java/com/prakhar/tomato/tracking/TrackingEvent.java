package com.prakhar.tomato.tracking;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.prakhar.tomato.orders.OrderStatus;
import com.prakhar.tomato.riders.location.dto.RiderLocationResponse;

import java.math.BigDecimal;
import java.util.UUID;

public record TrackingEvent(
        UUID id,
        OrderStatus status,
        BigDecimal total,
        @JsonProperty("rider_id") UUID riderId,
        @JsonProperty("location_status") LocationStatus locationStatus,
        RiderLocationResponse.Location location,
        @JsonProperty("eta_seconds") Long etaSeconds
) {
    boolean terminal() {
        return status == OrderStatus.DELIVERED || status == OrderStatus.CANCELLED;
    }

    public enum LocationStatus {UNASSIGNED, ONLINE, OFFLINE, UNAVAILABLE, FINISHED}
}
