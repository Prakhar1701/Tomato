package com.prakhar.tomato.tracking;

import com.prakhar.tomato.orders.OrderStatus;
import com.prakhar.tomato.riders.location.RiderLocation;
import com.prakhar.tomato.riders.location.RiderLocationException;
import com.prakhar.tomato.riders.location.RiderLocationService;
import com.prakhar.tomato.riders.location.dto.RiderLocationResponse;
import com.prakhar.tomato.tracking.TrackingEvent.LocationStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;

@Component
class TrackingReader {
    private final JdbcTemplate db;
    private final RiderLocationService locations;

    TrackingReader(JdbcTemplate db, RiderLocationService locations) {
        this.db = db;
        this.locations = locations;
    }

    Map<Key, TrackingEvent> read(List<Key> keys) {
        if (keys.isEmpty()) return Map.of();

        // Pair each order with its authenticated customer even on a background refresh.
        UUID[] orders = keys.stream().map(Key::orderId).toArray(UUID[]::new);
        UUID[] customers = keys.stream().map(Key::customerId).toArray(UUID[]::new);
        var routes = db.query("""
                SELECT o.id, o.customer_id, o.status, o.total, o.assigned_rider_id,
                       r.latitude, r.longitude, o.delivery_latitude, o.delivery_longitude
                FROM unnest(CAST(? AS uuid[]), CAST(? AS uuid[])) AS wanted(order_id, customer_id)
                JOIN orders o ON o.id = wanted.order_id AND o.customer_id = wanted.customer_id
                JOIN restaurant_profiles r ON r.actor_id = o.restaurant_id
                """, (rs, index) -> new Route(
                new Key(rs.getObject("id", UUID.class), rs.getObject("customer_id", UUID.class)),
                OrderStatus.valueOf(rs.getString("status")), rs.getBigDecimal("total"),
                rs.getObject("assigned_rider_id", UUID.class),
                rs.getDouble("latitude"), rs.getDouble("longitude"),
                rs.getDouble("delivery_latitude"), rs.getDouble("delivery_longitude")), orders, customers);

        // The JDBC query has finished before Redis access. Share results for this refresh only.
        Map<UUID, Optional<RiderLocation>> positions = new HashMap<>();
        Map<Key, TrackingEvent> events = new HashMap<>();
        boolean unavailable = false;
        for (Route route : routes) {
            UUID id = route.key().orderId();
            UUID rider = route.riderId();
            TrackingEvent event;
            if (route.status() == OrderStatus.DELIVERED || route.status() == OrderStatus.CANCELLED) {
                Long eta = route.status() == OrderStatus.DELIVERED ? 0L : null;
                event = new TrackingEvent(id, route.status(), route.total(), null, LocationStatus.FINISHED, null, eta);
            } else if (rider == null) {
                event = new TrackingEvent(id, route.status(), route.total(), null, LocationStatus.UNASSIGNED, null, null);
            } else {
                if (!unavailable) {
                    try {
                        positions.computeIfAbsent(rider, locations::latest);
                    } catch (RiderLocationException failure) {
                        // Avoid another connection timeout per order during a Redis outage.
                        unavailable = true;
                    }
                }
                // A later Redis error must not discard this rider's successful lookup.
                if (positions.containsKey(rider)) {
                    event = assigned(route, positions.get(rider));
                } else {
                    event = new TrackingEvent(id, route.status(), route.total(), rider,
                            LocationStatus.UNAVAILABLE, null, null);
                }
            }
            events.put(route.key(), event);
        }
        return events;
    }

    private TrackingEvent assigned(Route route, Optional<RiderLocation> result) {
        UUID id = route.key().orderId();
        if (result.isEmpty()) {
            return new TrackingEvent(id, route.status(), route.total(), route.riderId(),
                    LocationStatus.OFFLINE, null, null);
        }
        RiderLocation point = result.orElseThrow();
        long seconds = DeliveryEta.seconds(route.status(), point, route.pickupLat(), route.pickupLng(),
                route.deliveryLat(), route.deliveryLng());
        return new TrackingEvent(id, route.status(), route.total(), route.riderId(), LocationStatus.ONLINE,
                RiderLocationResponse.online(point).location(), seconds);
    }

    record Key(UUID orderId, UUID customerId) {
    }

    private record Route(Key key, OrderStatus status, BigDecimal total, UUID riderId,
                         double pickupLat, double pickupLng, double deliveryLat, double deliveryLng) {
    }
}
