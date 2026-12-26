package com.prakhar.tomato.dispatch;

import com.prakhar.tomato.riders.location.NearbyRider;
import com.prakhar.tomato.riders.location.RiderLocationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DispatchWorker {
    private static final Logger log = LoggerFactory.getLogger(DispatchWorker.class);
    private final DispatchQueue queue;
    private final RiderLocationService locations;
    private final DispatchMatcher matcher;
    private final int radiusMeters;

    public DispatchWorker(DispatchQueue queue, RiderLocationService locations, DispatchMatcher matcher,
                          @Value("${app.dispatch.radius-meters}") int radiusMeters) {
        if (radiusMeters <= 0) throw new IllegalArgumentException("Dispatch radius must be positive");
        this.queue = queue;
        this.locations = locations;
        this.matcher = matcher;
        this.radiusMeters = radiusMeters;
    }

    // No surrounding transaction. Commit the claim before contacting Redis.
    public boolean runOnce() {
        var due = queue.claim();
        if (due.isEmpty()) return false;
        var claim = due.get();
        try {
            var candidates = locations.nearby(claim.latitude(), claim.longitude(), radiusMeters)
                    .stream().map(NearbyRider::id).toList();
            matcher.match(claim, candidates);
            return true;
        } catch (RuntimeException failure) {
            log.warn("Dispatch failed for order {}. Scheduling a retry.", claim.orderId(), failure);
            queue.retry(claim);
            return false; // Don't run the rest of a batch during an outage.
        }
    }
}
