package com.prakhar.tomato.riders.location;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.List;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RiderLocationProperties.class)
@EnableScheduling
public class RiderLocationConfiguration {
    private static <T> RedisScript<T> script(String filename, Class<T> resultType) {
        var script = new DefaultRedisScript<T>();
        script.setLocation(new ClassPathResource("redis/" + filename));
        script.setResultType(resultType);
        return script;
    }

    @Bean
    RedisScript<List> updateRiderLocationScript() {
        return script("rider-location-update.lua", List.class);
    }

    @Bean
    RedisScript<List> readRiderLocationScript() {
        return script("rider-location-read.lua", List.class);
    }

    @Bean
    RedisScript<List> nearbyRidersScript() {
        return script("rider-location-nearby.lua", List.class);
    }

    @Bean
    RedisScript<Long> cleanupRidersScript() {
        return script("rider-location-cleanup.lua", Long.class);
    }
}
