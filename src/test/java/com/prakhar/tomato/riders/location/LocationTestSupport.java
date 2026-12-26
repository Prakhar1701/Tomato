package com.prakhar.tomato.riders.location;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;
import java.util.UUID;

abstract class LocationTestSupport {
    private static final String PREFIX = "tomato:test:locations:" + UUID.randomUUID();
    @Autowired
    protected RedisRiderLocationStore store;
    @Autowired
    protected StringRedisTemplate redis;
    @Autowired
    protected RiderLocationProperties properties;

    @DynamicPropertySource
    static void namespace(DynamicPropertyRegistry registry) {
        registry.add("app.rider-locations.key-prefix", () -> PREFIX);
        registry.add("app.rider-locations.cleanup-batch-size", () -> 2);
    }

    @BeforeEach
    @AfterEach
    void clearOurNamespace() {
        redis.delete(List.of(properties.geoKey(), properties.lastSeenKey(), properties.positionsKey()));
    }

    protected long serverNow() {
        var script = new DefaultRedisScript<Long>(
                "local t=redis.call('TIME'); return tonumber(t[1])*1000+math.floor(tonumber(t[2])/1000)", Long.class);
        return redis.execute(script, List.of());
    }

    protected void age(UUID id, long milliseconds) {
        String value = (String) redis.opsForHash().get(properties.positionsKey(), id.toString());
        String[] parts = value.split("\\|");
        String seen = Long.toString(serverNow() - milliseconds);
        redis.opsForHash().put(properties.positionsKey(), id.toString(),
                parts[0] + "|" + parts[1] + "|" + parts[2] + "|" + seen);
        redis.opsForZSet().add(properties.lastSeenKey(), id.toString(), Double.parseDouble(seen));
    }
}
