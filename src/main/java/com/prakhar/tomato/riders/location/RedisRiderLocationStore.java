package com.prakhar.tomato.riders.location;

import com.prakhar.tomato.riders.location.dto.RiderLocationRequest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class RedisRiderLocationStore {
    public static final long OFFLINE_AFTER_MS = 60_000;
    private static final long MAX_FUTURE_MS = 5_000;

    private final StringRedisTemplate redis;
    private final RiderLocationProperties properties;
    private final RedisScript<List> update;
    private final RedisScript<List> read;
    private final RedisScript<List> nearby;
    private final RedisScript<Long> cleanup;

    public RedisRiderLocationStore(StringRedisTemplate redis, RiderLocationProperties properties,
                                   @Qualifier("updateRiderLocationScript") RedisScript<List> update,
                                   @Qualifier("readRiderLocationScript") RedisScript<List> read,
                                   @Qualifier("nearbyRidersScript") RedisScript<List> nearby,
                                   @Qualifier("cleanupRidersScript") RedisScript<Long> cleanup) {
        this.redis = redis;
        this.properties = properties;
        this.update = update;
        this.read = read;
        this.nearby = nearby;
        this.cleanup = cleanup;
    }

    private static RiderLocation snapshot(UUID riderId, List<?> values, int offset) {
        return new RiderLocation(riderId, new BigDecimal(values.get(offset).toString()),
                new BigDecimal(values.get(offset + 1).toString()), instant(values.get(offset + 2)),
                instant(values.get(offset + 3)));
    }

    private static Instant instant(Object value) {
        return Instant.ofEpochMilli(new BigDecimal(value.toString()).longValueExact());
    }

    private static RiderLocationException invalidTimestamp() {
        return new RiderLocationException(HttpStatus.BAD_REQUEST, "INVALID_LOCATION_TIMESTAMP",
                "recorded_at must be within the last 60 seconds and at most 5 seconds in the future");
    }

    public RiderLocation upsert(UUID riderId, RiderLocationRequest request) {
        String observed = "";
        if (request.recordedAt() != null) {
            try {
                observed = Long.toString(request.recordedAt().toEpochMilli());
            } catch (ArithmeticException exception) {
                throw invalidTimestamp();
            }
        }
        List<?> result = run(update, keys(), riderId.toString(),
                request.lat().stripTrailingZeros().toPlainString(),
                request.lng().stripTrailingZeros().toPlainString(), observed,
                Long.toString(OFFLINE_AFTER_MS), Long.toString(MAX_FUTURE_MS));
        String outcome = result.getFirst().toString();
        return switch (outcome) {
            case "STORED", "DUPLICATE" -> snapshot(riderId, result, 1);
            case "INVALID_TIME" -> throw invalidTimestamp();
            case "STALE" -> throw new RiderLocationException(HttpStatus.CONFLICT, "STALE_RIDER_LOCATION",
                    "A newer location is already stored or this sample is no longer live");
            case "CONFLICT" -> throw new RiderLocationException(HttpStatus.CONFLICT, "LOCATION_TIMESTAMP_CONFLICT",
                    "The same recorded_at timestamp was already used with different coordinates");
            default -> throw new IllegalStateException("Unexpected rider location result");
        };
    }

    public Optional<RiderLocation> latest(UUID riderId) {
        List<?> result = run(read, List.of(properties.positionsKey(), properties.lastSeenKey()),
                riderId.toString(), Long.toString(OFFLINE_AFTER_MS));
        return result.isEmpty() ? Optional.empty() : Optional.of(snapshot(riderId, result, 0));
    }

    public List<NearbyRider> nearby(double latitude, double longitude, double radiusMeters) {
        if (!Double.isFinite(latitude) || Math.abs(latitude) > 85.05112878
                || !Double.isFinite(longitude) || Math.abs(longitude) > 180
                || !Double.isFinite(radiusMeters) || radiusMeters <= 0) {
            throw new IllegalArgumentException("Invalid nearby-rider search coordinates or radius");
        }
        List<?> result = run(nearby, keys(), Double.toString(latitude), Double.toString(longitude),
                Double.toString(radiusMeters), Long.toString(OFFLINE_AFTER_MS));
        List<NearbyRider> riders = new ArrayList<>();
        for (int i = 0; i < result.size(); i += 3) {
            riders.add(new NearbyRider(UUID.fromString(result.get(i).toString()),
                    Double.parseDouble(result.get(i + 1).toString()), instant(result.get(i + 2))));
        }
        return List.copyOf(riders);
    }

    public long evictOffline() {
        return run(cleanup, keys(), Long.toString(OFFLINE_AFTER_MS),
                Integer.toString(properties.cleanupBatchSize()));
    }

    private List<String> keys() {
        return List.of(properties.geoKey(), properties.lastSeenKey(), properties.positionsKey());
    }

    private <T> T run(RedisScript<T> script, List<String> keys, String... arguments) {
        try {
            T result = redis.execute(script, keys, (Object[]) arguments);
            if (result == null) {
                throw new IllegalStateException("Missing Redis script result");
            }
            return result;
        } catch (DataAccessException exception) {
            throw new RiderLocationException(HttpStatus.SERVICE_UNAVAILABLE, "LOCATION_STORE_UNAVAILABLE",
                    "Rider location store is unavailable", exception);
        }
    }
}
