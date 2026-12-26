package com.prakhar.tomato.restaurants;

import com.prakhar.tomato.actor.Actor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class RestaurantService {
    private final RestaurantProfileRepository profiles;

    public RestaurantService(RestaurantProfileRepository profiles) {
        this.profiles = profiles;
    }

    @Transactional(readOnly = true)
    public void requireExists(UUID restaurantId) {
        if (!profiles.existsById(restaurantId)) {
            throw new RestaurantNotFoundException();
        }
    }

    @Transactional
    public RestaurantProfile createProfile(Actor actor, double latitude, double longitude) {
        return profiles.save(new RestaurantProfile(actor, latitude, longitude));
    }
}
