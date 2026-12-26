package com.prakhar.tomato.riders;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRole;
import jakarta.persistence.*;

import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "rider_profiles")
public class RiderProfile {
    @Id
    @Column(name = "actor_id")
    private UUID actorId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "actor_id", nullable = false)
    private Actor actor;

    @Column(nullable = false)
    private int capacity;

    @Column(name = "initial_latitude", nullable = false)
    private double initialLatitude;

    @Column(name = "initial_longitude", nullable = false)
    private double initialLongitude;

    protected RiderProfile() {
    }

    public RiderProfile(Actor actor, int capacity, double latitude, double longitude) {
        this.actor = Objects.requireNonNull(actor);
        if (actor.getRole() != ActorRole.RIDER) {
            throw new IllegalArgumentException("A rider profile requires a RIDER actor");
        }
        if (capacity < 1) {
            throw new IllegalArgumentException("Rider capacity must be positive");
        }
        this.capacity = capacity;
        this.initialLatitude = latitude;
        this.initialLongitude = longitude;
    }

    public UUID getActorId() {
        return actorId;
    }

    public int getCapacity() {
        return capacity;
    }

    public double getInitialLatitude() {
        return initialLatitude;
    }

    public double getInitialLongitude() {
        return initialLongitude;
    }
}
