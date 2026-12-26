package com.prakhar.tomato.restaurants;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRole;
import jakarta.persistence.*;

import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "restaurant_profiles")
public class RestaurantProfile {
    @Id
    @Column(name = "actor_id")
    private UUID actorId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "actor_id", nullable = false)
    private Actor actor;

    @Column(nullable = false)
    private double latitude;

    @Column(nullable = false)
    private double longitude;

    protected RestaurantProfile() {
    }

    public RestaurantProfile(Actor actor, double latitude, double longitude) {
        this.actor = Objects.requireNonNull(actor);
        if (actor.getRole() != ActorRole.RESTAURANT) {
            throw new IllegalArgumentException("A restaurant profile requires a RESTAURANT actor");
        }
        this.latitude = latitude;
        this.longitude = longitude;
    }

    public UUID getActorId() {
        return actorId;
    }

    public double getLatitude() {
        return latitude;
    }

    public double getLongitude() {
        return longitude;
    }
}
