package com.prakhar.tomato.dispatch;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.scheduling.config.ScheduledTaskHolder;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.dispatch.worker-enabled=true")
@AutoConfigureMockMvc
class DispatchSchedulerTests extends DispatchTestSupport {
    @Autowired
    ScheduledTaskHolder schedules;

    @AfterAll
    void stopPollingBeforeDroppingTheTestSchema() {
        schedules.getScheduledTasks().forEach(task -> task.cancel(false));
    }

    @Test
    void committedReadyJobIsDispatchedWithoutAnExplicitWorkerCall() throws Exception {
        ping(near, 28.614);
        var orderId = ready();
        await().atMost(8, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(offers.list(near.getId())).hasSize(1));
        assertThat(offers.list(near.getId()).getFirst().orderId()).isEqualTo(orderId);
        accept(near, offer(near)).andExpect(status().isOk());
        assertThat(count("dispatch_jobs WHERE processed_at IS NULL")).isZero();
    }
}
