package com.prakhar.tomato.riders.location;

import com.prakhar.tomato.riders.location.dto.RiderLocationRequest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "app.admin-bootstrap.enabled=false")
class RedisRiderLocationStoreTests extends LocationTestSupport {
    private RiderLocationRequest ping(String lat, String lng, Instant recorded) {
        return new RiderLocationRequest(new BigDecimal(lat), new BigDecimal(lng), recorded);
    }

    @Test
    void storesLatestPositionInAllThreeStructures() {
        UUID id = UUID.randomUUID();
        RiderLocation saved = store.upsert(id, ping("28.6139", "77.2090", null));
        assertThat(store.latest(id)).contains(saved);
        assertThat(saved.recordedAt()).isEqualTo(saved.lastSeenAt());
        assertThat(redis.opsForZSet().score(properties.geoKey(), id.toString())).isNotNull();
        assertThat(redis.opsForZSet().score(properties.lastSeenKey(), id.toString())).isNotNull();
        assertThat(redis.opsForHash().hasKey(properties.positionsKey(), id.toString())).isTrue();
        store.upsert(id, ping("28.6140", "77.2091", null));
        assertThat(redis.opsForZSet().size(properties.geoKey())).isEqualTo(1);
        assertThat(redis.opsForHash().size(properties.positionsKey())).isEqualTo(1);
        assertThat(store.latest(id).orElseThrow().lat()).isEqualByComparingTo("28.6140");
    }

    @Test
    void radiusSearchIsNearestFirstAndUsesLongitudeLatitudeCorrectly() {
        UUID nearest = UUID.randomUUID(), second = UUID.randomUUID(), outside = UUID.randomUUID();
        store.upsert(nearest, ping("28.6139", "77.2090", null));
        store.upsert(second, ping("28.6149", "77.2090", null));
        store.upsert(outside, ping("28.6439", "77.2090", null));
        var candidates = store.nearby(28.6139, 77.2090, 500);
        assertThat(candidates).extracting(NearbyRider::id).containsExactly(nearest, second);
        assertThat(candidates.get(0).distanceMeters()).isLessThan(1);
        assertThat(candidates.get(1).distanceMeters()).isBetween(100.0, 125.0);
    }

    @Test
    void offlineAfterSixtySecondsWithoutWaitingForCleanup() {
        UUID id = UUID.randomUUID();
        store.upsert(id, ping("28.6139", "77.2090", null));
        age(id, 60_000);
        assertThat(redis.opsForHash().hasKey(properties.positionsKey(), id.toString())).isTrue();
        assertThat(store.latest(id)).isEmpty();
        assertThat(store.nearby(28.6139, 77.2090, 500)).isEmpty();
    }

    @Test
    void staleNearestDoesNotHideFartherOnlineRider() {
        UUID stale = UUID.randomUUID(), online = UUID.randomUUID();
        store.upsert(stale, ping("28.6139", "77.2090", null));
        store.upsert(online, ping("28.6149", "77.2090", null));
        age(stale, 65_000);
        assertThat(store.nearby(28.6139, 77.2090, 500))
                .extracting(NearbyRider::id).containsExactly(online);
    }

    @Test
    void cleanupIsBoundedAndRemovesAllIndexesOnlyForStaleRiders() {
        List<UUID> stale = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            UUID id = UUID.randomUUID();
            store.upsert(id, ping("28.6139", "77.2090", null));
            age(id, 65_000);
            stale.add(id);
        }
        UUID online = UUID.randomUUID();
        store.upsert(online, ping("28.6139", "77.2090", null));
        assertThat(store.evictOffline()).isEqualTo(2);
        assertThat(store.evictOffline()).isEqualTo(1);
        assertThat(store.evictOffline()).isZero();
        assertThat(store.latest(online)).isPresent();
        for (UUID id : stale) {
            assertThat(redis.opsForZSet().score(properties.geoKey(), id.toString())).isNull();
            assertThat(redis.opsForZSet().score(properties.lastSeenKey(), id.toString())).isNull();
            assertThat(redis.opsForHash().hasKey(properties.positionsKey(), id.toString())).isFalse();
        }
    }

    @Test
    void timestampedRetryDoesNotRefreshHeartbeatAndNormalizesDecimals() {
        UUID id = UUID.randomUUID();
        Instant observed = Instant.ofEpochMilli(serverNow() - 1000);
        RiderLocation first = store.upsert(id, ping("28.613900", "77.209000", observed));
        age(id, 30_000);
        Instant priorSeen = store.latest(id).orElseThrow().lastSeenAt();
        RiderLocation duplicate = store.upsert(id, ping("28.6139", "77.209", observed));
        assertThat(duplicate.lastSeenAt()).isEqualTo(priorSeen);
        assertThat(duplicate.recordedAt()).isEqualTo(first.recordedAt());
    }

    @Test
    void oldOrConflictingUpdatesCannotOverwriteLatestPosition() {
        UUID id = UUID.randomUUID();
        Instant observed = Instant.ofEpochMilli(serverNow() - 1000);
        RiderLocation saved = store.upsert(id, ping("28.6139", "77.2090", observed));
        assertThatThrownBy(() -> store.upsert(id, ping("28.62", "77.21", observed.minusSeconds(1))))
                .isInstanceOfSatisfying(RiderLocationException.class,
                        e -> assertThat(e.getCode()).isEqualTo("STALE_RIDER_LOCATION"));
        assertThatThrownBy(() -> store.upsert(id, ping("28.62", "77.21", observed)))
                .isInstanceOfSatisfying(RiderLocationException.class,
                        e -> assertThat(e.getCode()).isEqualTo("LOCATION_TIMESTAMP_CONFLICT"));
        assertThat(store.latest(id)).contains(saved);
    }

    @Test
    void timestampsOutsideWindowAreRejected() {
        for (long offset : List.of(-600_000L, 600_000L)) {
            UUID id = UUID.randomUUID();
            assertThatThrownBy(() -> store.upsert(id, ping("28.6139", "77.2090",
                    Instant.ofEpochMilli(serverNow() + offset))))
                    .isInstanceOfSatisfying(RiderLocationException.class,
                            e -> assertThat(e.getCode()).isEqualTo("INVALID_LOCATION_TIMESTAMP"));
            assertThat(store.latest(id)).isEmpty();
        }
    }

    @Test
    void untimestampedStationaryPingRefreshesPresence() {
        UUID id = UUID.randomUUID();
        store.upsert(id, ping("28.6139", "77.2090", null));
        age(id, 30_000);
        Instant before = store.latest(id).orElseThrow().lastSeenAt();
        assertThat(store.upsert(id, ping("28.6139", "77.2090", null)).lastSeenAt()).isAfter(before);
    }

    @Test
    void incompletePositionIsExcludedRatherThanReturnedAsOnline() {
        UUID id = UUID.randomUUID();
        store.upsert(id, ping("28.6139", "77.2090", null));
        redis.opsForHash().delete(properties.positionsKey(), id.toString());
        assertThat(store.latest(id)).isEmpty();
        assertThat(store.nearby(28.6139, 77.2090, 500)).isEmpty();
    }

    @Test
    void cleanupRacingWithPingLeavesAFreshCompletePosition() throws Exception {
        try (var workers = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 10; i++) {
                UUID id = UUID.randomUUID();
                store.upsert(id, ping("28.6139", "77.2090", null));
                age(id, 65_000);
                var start = new CyclicBarrier(2);
                var clean = workers.submit(() -> {
                    start.await();
                    return store.evictOffline();
                });
                var write = workers.submit(() -> {
                    start.await();
                    return store.upsert(id, ping("28.6149", "77.2090", null));
                });
                clean.get();
                write.get();
                assertThat(store.latest(id)).isPresent();
                assertThat(store.nearby(28.6149, 77.2090, 50)).extracting(NearbyRider::id).contains(id);
            }
        }
    }

    @Test
    void parallelTimestampedPingsKeepNewestSample() throws Exception {
        UUID id = UUID.randomUUID();
        long newest = serverNow() - 1000;
        var start = new CyclicBarrier(8);
        var jobs = new ArrayList<Callable<Void>>();
        for (int i = 0; i < 8; i++) {
            int offset = i;
            jobs.add(() -> {
                start.await();
                try {
                    store.upsert(id, ping("28.6139", "77.2090", Instant.ofEpochMilli(newest - offset * 1000L)));
                } catch (RiderLocationException e) {
                    assertThat(e.getCode()).isEqualTo("STALE_RIDER_LOCATION");
                }
                return null;
            });
        }
        try (var workers = Executors.newFixedThreadPool(8)) {
            for (var future : workers.invokeAll(jobs)) future.get();
        }
        assertThat(store.latest(id).orElseThrow().recordedAt()).isEqualTo(Instant.ofEpochMilli(newest));
    }
}
