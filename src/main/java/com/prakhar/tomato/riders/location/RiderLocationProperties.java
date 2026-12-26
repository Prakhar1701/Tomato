package com.prakhar.tomato.riders.location;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.rider-locations")
public record RiderLocationProperties(String keyPrefix, boolean cleanupEnabled,
                                      int cleanupBatchSize, long cleanupIntervalMs) {
    public RiderLocationProperties {
        if (keyPrefix == null || keyPrefix.isBlank() || keyPrefix.length() > 128
                || keyPrefix.contains("{") || keyPrefix.contains("}")) {
            throw new IllegalArgumentException("Rider location key prefix must be nonblank and contain no braces");
        }
        if (cleanupBatchSize < 1 || cleanupBatchSize > 1000 || cleanupIntervalMs < 100) {
            throw new IllegalArgumentException("Invalid rider cleanup batch size or interval");
        }
    }

    public String geoKey() {
        return "{" + keyPrefix + "}:geo";
    }

    public String lastSeenKey() {
        return "{" + keyPrefix + "}:last_seen";
    }

    public String positionsKey() {
        return "{" + keyPrefix + "}:positions";
    }
}
