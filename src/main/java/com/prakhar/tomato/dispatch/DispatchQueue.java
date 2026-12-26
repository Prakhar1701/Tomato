package com.prakhar.tomato.dispatch;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class DispatchQueue {
    private final DispatchJobRepository jobs;

    public DispatchQueue(DispatchJobRepository jobs) {
        this.jobs = jobs;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(UUID orderId) {
        jobs.enqueue(orderId);
    }
}
