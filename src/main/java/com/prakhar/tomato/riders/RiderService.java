package com.prakhar.tomato.riders;

import com.prakhar.tomato.actor.Actor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class RiderService {
    private final RiderProfileRepository profiles;

    public RiderService(RiderProfileRepository profiles) {
        this.profiles = profiles;
    }

    @Transactional(readOnly = true)
    public void requireExists(UUID riderId) {
        if (!profiles.existsById(riderId)) {
            throw new RiderNotFoundException();
        }
    }

    @Transactional
    public RiderProfile createProfile(Actor actor, int capacity, double latitude, double longitude) {
        return profiles.save(new RiderProfile(actor, capacity, latitude, longitude));
    }
}
