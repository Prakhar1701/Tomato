package com.prakhar.tomato.orders;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRepository;
import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.restaurants.RestaurantService;
import com.prakhar.tomato.riders.RiderService;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.UUID;

final class OrderStatusFixtures {
    private OrderStatusFixtures() {
    }

    static Fixture create(ActorRepository actors, RestaurantService restaurants,
                          RiderService riders, OrderRepository orders) {
        Actor customer = actors.saveAndFlush(new Actor(ActorRole.CUSTOMER));
        Actor otherCustomer = actors.saveAndFlush(new Actor(ActorRole.CUSTOMER));
        Actor restaurant = actors.saveAndFlush(new Actor(ActorRole.RESTAURANT));
        Actor otherRestaurant = actors.saveAndFlush(new Actor(ActorRole.RESTAURANT));
        Actor rider = actors.saveAndFlush(new Actor(ActorRole.RIDER));
        Actor otherRider = actors.saveAndFlush(new Actor(ActorRole.RIDER));
        Actor admin = actors.saveAndFlush(new Actor(ActorRole.ADMIN));
        restaurants.createProfile(restaurant, 28.6139, 77.2090);
        restaurants.createProfile(otherRestaurant, 28.6139, 77.2090);
        riders.createProfile(rider, 2, 28.6139, 77.2090);
        riders.createProfile(otherRider, 2, 28.6139, 77.2090);
        UUID orderId = UUID.randomUUID();
        orders.insertIfAbsent(orderId, customer.getId(), restaurant.getId(), new BigDecimal("250.00"),
                28.6200, 77.2100, "status-fixture", "a".repeat(64));
        return new Fixture(orderId, customer, otherCustomer, restaurant, otherRestaurant, rider, otherRider, admin);
    }

    static void seed(JdbcTemplate jdbc, Fixture fixture, OrderStatus status, boolean paid, boolean assigned) {
        jdbc.update("""
                UPDATE orders SET status = ?,
                    paid_at = CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE NULL END,
                    assigned_rider_id = ?, status_changed_at = CURRENT_TIMESTAMP - INTERVAL '1 hour'
                WHERE id = ?
                """, status.name(), paid, assigned ? fixture.rider().getId() : null, fixture.orderId());
    }

    static void delete(JdbcTemplate jdbc, Fixture fixture) {
        jdbc.update("DELETE FROM dispatch_jobs WHERE order_id = ?", fixture.orderId());
        jdbc.update("DELETE FROM orders WHERE id = ?", fixture.orderId());
        jdbc.update("DELETE FROM rider_profiles WHERE actor_id IN (?, ?)",
                fixture.rider().getId(), fixture.otherRider().getId());
        jdbc.update("DELETE FROM restaurant_profiles WHERE actor_id IN (?, ?)",
                fixture.restaurant().getId(), fixture.otherRestaurant().getId());
        jdbc.update("DELETE FROM actors WHERE id IN (?, ?, ?, ?, ?, ?, ?)",
                fixture.customer().getId(), fixture.otherCustomer().getId(), fixture.restaurant().getId(),
                fixture.otherRestaurant().getId(), fixture.rider().getId(), fixture.otherRider().getId(),
                fixture.admin().getId());
    }

    record Fixture(UUID orderId, Actor customer, Actor otherCustomer, Actor restaurant, Actor otherRestaurant,
                   Actor rider, Actor otherRider, Actor admin) {
        Actor actor(ActorRole role) {
            return switch (role) {
                case CUSTOMER -> customer;
                case RESTAURANT -> restaurant;
                case RIDER -> rider;
                case ADMIN -> admin;
            };
        }
    }
}
