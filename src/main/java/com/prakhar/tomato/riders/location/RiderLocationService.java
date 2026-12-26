package com.prakhar.tomato.riders.location;

import com.prakhar.tomato.riders.RiderService;
import com.prakhar.tomato.riders.location.dto.RiderLocationRequest;
import com.prakhar.tomato.riders.location.dto.RiderLocationResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class RiderLocationService {
    private final RiderService riders;
    private final RedisRiderLocationStore locations;

    public RiderLocationService(RiderService riders, RedisRiderLocationStore locations) {
        this.riders = riders;
        this.locations = locations;
    }

    @PreAuthorize("hasRole('RIDER') and #riderId.toString() == authentication.name")
    public RiderLocationResponse ingest(UUID riderId, RiderLocationRequest request) {
        riders.requireExists(riderId);
        return RiderLocationResponse.online(locations.upsert(riderId, request));
    }

    @PreAuthorize("hasRole('ADMIN') or (hasRole('RIDER') and #riderId.toString() == authentication.name)")
    public RiderLocationResponse get(UUID riderId) {
        riders.requireExists(riderId);
        return locations.latest(riderId).map(RiderLocationResponse::online)
                .orElseGet(() -> RiderLocationResponse.offline(riderId));
    }

    // Internal read operations for dispatch/tracking after their own access checks.
    public Optional<RiderLocation> latest(UUID riderId) {
        return locations.latest(riderId);
    }

    public List<NearbyRider> nearby(double latitude, double longitude, double radiusMeters) {
        return locations.nearby(latitude, longitude, radiusMeters);
    }
}
