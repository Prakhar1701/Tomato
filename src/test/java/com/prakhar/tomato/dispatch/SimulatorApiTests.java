package com.prakhar.tomato.dispatch;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

// Opt in to the full Python HTTP simulation; ordinary Maven tests retain their usual runtime.
@EnabledIfSystemProperty(named = "simulator.integration", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.dispatch.worker-enabled=true", "app.eval.enabled=true",
                "app.payments.webhook.secret=whsec_aiopen_r2_test"})
@AutoConfigureMockMvc
class SimulatorApiTests extends DispatchTestSupport {
    @Value("${local.server.port}")
    int port;
    @Autowired
    JsonMapper json;
    @Autowired
    ScheduledTaskHolder schedules;

    @AfterAll
    void stopPollingBeforeDroppingTheTestSchema() {
        schedules.getScheduledTasks().forEach(task -> task.cancel(false));
    }

    @Test
    @Timeout(value = 240, unit = TimeUnit.SECONDS)
    void twoHundredOrdersAndOneHundredMovingRidersFinishThroughRealHttp() throws Exception {
        String name = "g2-api-" + UUID.randomUUID();
        Path report = Path.of("target", name + ".json").toAbsolutePath();
        Path log = Path.of("target", name + ".log").toAbsolutePath();
        Files.createDirectories(report.getParent());
        var builder = new ProcessBuilder("python3", "scripts/simulate.py", "--base-url",
                "http://127.0.0.1:" + port, "--orders", "200", "--riders", "100",
                "--timeout-seconds", "180", "--report", report.toString());
        builder.environment().put("PAYMENT_WEBHOOK_SECRET", "whsec_aiopen_r2_test");
        builder.environment().put("PYTHONDONTWRITEBYTECODE", "1");
        builder.redirectErrorStream(true).redirectOutput(log.toFile());
        Process process = builder.start();
        try {
            boolean exited = process.waitFor(210, TimeUnit.SECONDS);
            assertThat(exited).as("Simulator process deadline; log %s", log).isTrue();
            assertThat(process.exitValue()).as("Simulator output%n%s", Files.readString(log)).isZero();
            var result = json.readTree(Files.readString(report));
            assertThat(result.get("success").asBoolean()).isTrue();
            for (String field : new String[]{"created", "paid", "restaurant_accepted", "ready", "assigned",
                    "picked_up", "delivered"}) {
                assertThat(result.get(field).asInt()).as(field).isEqualTo(200);
            }
            assertThat(result.get("moving_riders").asInt()).isEqualTo(100);
            assertThat(result.get("location_pings").asInt()).isGreaterThanOrEqualTo(200);
            assertThat(result.get("max_active_per_rider").asInt()).isBetween(1, 2);
            assertThat(result.get("double_assignment_violations").asInt()).isZero();
            assertThat(result.get("capacity_violations").asInt()).isZero();
            assertThat(count("orders WHERE status='DELIVERED'")).isEqualTo(200);
            assertThat(count("rider_offers WHERE state='ACCEPTED'")).isEqualTo(200);
            assertThat(count("(SELECT order_id FROM rider_offers WHERE state='ACCEPTED' "
                    + "GROUP BY order_id HAVING count(*)>1) duplicates")).isZero();
            assertThat(redis.opsForHash().size(keys.positionsKey())).isEqualTo(100L);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(10, TimeUnit.SECONDS);
            }
        }
    }
}
