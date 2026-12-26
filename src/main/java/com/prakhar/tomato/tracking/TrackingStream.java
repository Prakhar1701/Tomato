package com.prakhar.tomato.tracking;

import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

final class TrackingStream {
    private final TrackingReader.Key key;
    private final Instant expiresAt;
    private final SseEmitter emitter;
    private final Consumer<TrackingStream> remove;
    private final AtomicBoolean writing = new AtomicBoolean();
    private volatile TrackingEvent last;
    private volatile Instant nextHeartbeat;

    TrackingStream(TrackingReader.Key key, Instant expiresAt, long timeoutMs, Consumer<TrackingStream> remove) {
        this.key = key;
        this.expiresAt = expiresAt;
        this.remove = remove;
        this.emitter = new SseEmitter(timeoutMs);
        emitter.onCompletion(() -> remove.accept(this));
        emitter.onTimeout(this::finish);
        emitter.onError(error -> remove.accept(this));
    }

    TrackingReader.Key key() {
        return key;
    }

    SseEmitter open(TrackingEvent first) throws IOException {
        send(first);
        return emitter;
    }

    void refresh(TrackingEvent current) {
        if (current == null || !Instant.now().isBefore(expiresAt)) {
            finish();
            return;
        }
        if (current.equals(last) && Instant.now().isBefore(nextHeartbeat)) return;
        if (!writing.compareAndSet(false, true)) return;

        // A slow socket may skip an intermediate snapshot. It never queues unbounded writes.
        Thread.startVirtualThread(() -> {
            try {
                if (!Instant.now().isBefore(expiresAt)) {
                    finish();
                } else if (!current.equals(last)) {
                    send(current);
                } else {
                    emitter.send(SseEmitter.event().comment("keepalive"));
                    nextHeartbeat = Instant.now().plusSeconds(15);
                }
            } catch (IOException | IllegalStateException disconnected) {
                // The servlet container handles the async error after a failed write.
                remove.accept(this);
            } finally {
                writing.set(false);
            }
        });
    }

    private void send(TrackingEvent event) throws IOException {
        emitter.send(SseEmitter.event().name("tracking").data(event, MediaType.APPLICATION_JSON));
        last = event;
        nextHeartbeat = Instant.now().plusSeconds(15);
        if (event.terminal()) finish();
    }

    void finish() {
        remove.accept(this);
        emitter.complete();
    }
}
