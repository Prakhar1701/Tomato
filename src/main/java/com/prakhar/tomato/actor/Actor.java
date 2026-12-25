package com.prakhar.tomato.actor;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "actors")
public class Actor {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ActorRole role;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Actor() {
    }

    public Actor(ActorRole role) {
        this.role = Objects.requireNonNull(role, "role is required");
    }

    @PrePersist
    private void beforeInsert() {
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public ActorRole getRole() {
        return role;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
