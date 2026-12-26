package com.prakhar.tomato.tracking;

import com.prakhar.tomato.orders.OrderNotFoundException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class TrackingService {
    private final TrackingReader reader;
    private final Set<TrackingStream> streams = ConcurrentHashMap.newKeySet();

    TrackingService(TrackingReader reader) {
        this.reader = reader;
    }

    private static long remainingMillis(Instant expiresAt) {
        long remaining = Duration.between(Instant.now(), expiresAt).toMillis();
        if (remaining <= 0) throw new CredentialsExpiredException("Token expired");
        return remaining;
    }

    @PreAuthorize("hasRole('CUSTOMER') and #customerId.toString() == authentication.name")
    public SseEmitter subscribe(UUID orderId, UUID customerId, Instant expiresAt) throws IOException {
        remainingMillis(expiresAt);
        var key = new TrackingReader.Key(orderId, customerId);
        TrackingEvent first = reader.read(List.of(key)).get(key);
        // The token can expire while PostgreSQL or Redis is answering.
        long timeoutMs = remainingMillis(expiresAt);
        if (first == null) throw new OrderNotFoundException();

        var stream = new TrackingStream(key, expiresAt, timeoutMs, streams::remove);
        SseEmitter emitter = stream.open(first);
        if (!first.terminal()) streams.add(stream);
        return emitter;
    }

    @Scheduled(fixedDelayString = "${app.tracking.refresh-ms:1000}")
    public void refresh() {
        if (streams.isEmpty()) return;
        // Use the same snapshot of subscribers for querying and sending. A new subscriber
        // that arrives during this query must wait for the next pass.
        var clients = List.copyOf(streams);
        var keys = clients.stream().map(TrackingStream::key).distinct().toList();
        try {
            var snapshots = reader.read(keys);
            clients.forEach(client -> client.refresh(snapshots.get(client.key())));
        } catch (DataAccessException databaseUnavailable) {
            // The latest state and ownership cannot be verified. Reconnect for a fresh snapshot.
            clients.forEach(TrackingStream::finish);
            throw databaseUnavailable;
        }
    }
}
