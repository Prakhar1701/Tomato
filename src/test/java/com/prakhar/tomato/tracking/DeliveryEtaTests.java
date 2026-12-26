package com.prakhar.tomato.tracking;

import com.prakhar.tomato.orders.OrderStatus;
import com.prakhar.tomato.riders.location.RiderLocation;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DeliveryEtaTests {
    private RiderLocation at(double latitude) {
        return new RiderLocation(UUID.randomUUID(), BigDecimal.valueOf(latitude), BigDecimal.ZERO,
                Instant.EPOCH, Instant.EPOCH);
    }

    @Test
    void oneKilometreWithTheRoadAllowanceTakesAbout225Seconds() {
        long eta = DeliveryEta.seconds(OrderStatus.PICKED_UP, at(0), 1, 1, 0.009, 0);
        assertThat(eta).isBetween(224L, 227L);
    }

    @Test
    void beforePickupTheRouteMustPassThroughTheRestaurant() {
        // Even if the rider starts at the customer's address, food must be collected.
        long ready = DeliveryEta.seconds(OrderStatus.READY, at(0), 0.009, 0, 0, 0);
        long pickedUp = DeliveryEta.seconds(OrderStatus.PICKED_UP, at(0), 0.009, 0, 0, 0);
        assertThat(ready).isBetween(538L, 544L);
        assertThat(pickedUp).isEqualTo(1L);
    }

    @Test
    void approachingTheCustomerAfterPickupReducesRemainingTime() {
        long earlier = DeliveryEta.seconds(OrderStatus.PICKED_UP, at(0), 0, 0, 0.02, 0);
        long later = DeliveryEta.seconds(OrderStatus.PICKED_UP, at(0.015), 0, 0, 0.02, 0);
        assertThat(later).isPositive().isLessThan(earlier);
    }
}
