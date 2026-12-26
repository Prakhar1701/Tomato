package com.prakhar.tomato.tracking;

import com.prakhar.tomato.orders.OrderStatus;
import com.prakhar.tomato.riders.location.RiderLocation;

final class DeliveryEta {
    private static final double EARTH_RADIUS_METERS = 6_371_000;
    private static final double ROAD_FACTOR = 1.25;
    private static final double METERS_PER_SECOND = 20_000.0 / 3600;
    private static final long PICKUP_SECONDS = 90;

    private DeliveryEta() {
    }

    static long seconds(OrderStatus status, RiderLocation rider, double pickupLat, double pickupLng,
                        double deliveryLat, double deliveryLng) {
        double lat = rider.lat().doubleValue();
        double lng = rider.lng().doubleValue();
        double meters;
        long handling;
        if (status == OrderStatus.READY) {
            meters = distance(lat, lng, pickupLat, pickupLng)
                    + distance(pickupLat, pickupLng, deliveryLat, deliveryLng);
            handling = PICKUP_SECONDS;
        } else if (status == OrderStatus.PICKED_UP) {
            meters = distance(lat, lng, deliveryLat, deliveryLng);
            handling = 0;
        } else {
            throw new IllegalArgumentException("ETA requires an active delivery");
        }
        return Math.max(1L, handling + (long) Math.ceil(meters * ROAD_FACTOR / METERS_PER_SECOND));
    }

    // Haversine distance on a sphere. Clamp rounding error near antipodal points.
    private static double distance(double lat1, double lng1, double lat2, double lng2) {
        double dy = Math.sin(Math.toRadians(lat2 - lat1) / 2);
        double dx = Math.sin(Math.toRadians(lng2 - lng1) / 2);
        double a = dy * dy + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * dx * dx;
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.sqrt(Math.clamp(a, 0.0, 1.0)));
    }
}
