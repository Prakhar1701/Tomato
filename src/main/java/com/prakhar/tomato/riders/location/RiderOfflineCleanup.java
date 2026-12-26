package com.prakhar.tomato.riders.location;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "app.rider-locations", name = "cleanup-enabled",
        havingValue = "true", matchIfMissing = true)
public class RiderOfflineCleanup {
    private static final Logger log = LoggerFactory.getLogger(RiderOfflineCleanup.class);
    private final RedisRiderLocationStore locations;

    public RiderOfflineCleanup(RedisRiderLocationStore locations) {
        this.locations = locations;
    }

    @Scheduled(fixedDelayString = "${app.rider-locations.cleanup-interval-ms:5000}",
            initialDelayString = "${app.rider-locations.cleanup-interval-ms:5000}")
    public void evictOffline() {
        try {
            locations.evictOffline();
        } catch (RiderLocationException exception) {
            log.warn("Rider location cleanup failed; the next scheduled run will retry", exception);
        }
    }
}
