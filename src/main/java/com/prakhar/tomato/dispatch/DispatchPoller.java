package com.prakhar.tomato.dispatch;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "app.dispatch", name = "worker-enabled", havingValue = "true")
public class DispatchPoller {
    private final DispatchWorker worker;
    private final int batchSize;

    public DispatchPoller(DispatchWorker worker, @Value("${app.dispatch.batch-size}") int batchSize) {
        if (batchSize < 1) throw new IllegalArgumentException("Dispatch batch size must be positive");
        this.worker = worker;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${app.dispatch.poll-delay-ms}")
    public void poll() {
        for (int i = 0; i < batchSize; i++) {
            if (!worker.runOnce()) break;
        }
    }
}
