package com.prakhar.tomato.support;

import com.prakhar.tomato.orders.OrderNotFoundException;
import com.prakhar.tomato.orders.OrderStatus;
import com.prakhar.tomato.riders.location.RiderLocationException;
import com.prakhar.tomato.riders.location.RiderLocationService;
import com.prakhar.tomato.riders.location.dto.RiderLocationResponse;
import com.prakhar.tomato.tracking.TrackingEvent.LocationStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Component
public class SupportFactsReader {
    private final JdbcTemplate db;
    private final RiderLocationService locations;

    public SupportFactsReader(JdbcTemplate db, RiderLocationService locations) {
        this.db = db;
        this.locations = locations;
    }

    // Verify ownership before spending a provider request or disclosing any order data.
    @PreAuthorize("hasRole('CUSTOMER') and #customerId.toString() == authentication.name")
    public void requireOwned(UUID orderId, UUID customerId) {
        if (!Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM orders WHERE id = ? AND customer_id = ?)
                """, Boolean.class, orderId, customerId))) {
            throw new OrderNotFoundException();
        }
    }

    // One SQL statement observes status, payment, assignment and offer evidence together.
    @PreAuthorize("hasRole('CUSTOMER') and #customerId.toString() == authentication.name")
    public SupportSnapshot readOwned(UUID orderId, UUID customerId) {
        Row row = db.query("""
                        SELECT o.id, o.status, o.total, o.paid_at IS NOT NULL AS paid,
                               o.assigned_rider_id, o.status_changed_at, statement_timestamp() AS observed_at,
                               EXISTS (SELECT 1 FROM rider_offers f WHERE f.order_id = o.id
                                       AND f.state = 'PENDING' AND f.expires_at > statement_timestamp()) AS live_offer,
                               (SELECT count(*) FROM rider_offers f
                                WHERE f.order_id = o.id AND f.state = 'EXPIRED') AS expired_offers
                        FROM orders o WHERE o.id = ? AND o.customer_id = ?
                        """, (rs, index) -> new Row(rs.getObject("id", UUID.class),
                        OrderStatus.valueOf(rs.getString("status")), rs.getBigDecimal("total"),
                        rs.getBoolean("paid"), rs.getObject("assigned_rider_id", UUID.class),
                        rs.getTimestamp("status_changed_at").toInstant(), rs.getTimestamp("observed_at").toInstant(),
                        rs.getBoolean("live_offer"), rs.getInt("expired_offers")), orderId, customerId)
                .stream().findFirst().orElseThrow(OrderNotFoundException::new);

        boolean terminal = row.status() == OrderStatus.DELIVERED || row.status() == OrderStatus.CANCELLED;
        UUID riderId = terminal ? null : row.riderId();
        LocationStatus presence = terminal ? LocationStatus.FINISHED : LocationStatus.UNASSIGNED;
        RiderLocationResponse.Location point = null;
        // The database query has completed. No connection or transaction waits on Redis.
        if (riderId != null) {
            try {
                var latest = locations.latest(riderId);
                presence = latest.isPresent() ? LocationStatus.ONLINE : LocationStatus.OFFLINE;
                point = latest.map(RiderLocationResponse::online).map(RiderLocationResponse::location).orElse(null);
            } catch (RiderLocationException unavailable) {
                presence = LocationStatus.UNAVAILABLE;
            }
        }
        return new SupportSnapshot(row.id(), row.status(), row.total(), row.paid(), riderId,
                row.statusChangedAt(), row.observedAt(), row.liveOffer(), row.expiredOffers(), presence, point);
    }

    private record Row(UUID id, OrderStatus status, BigDecimal total, boolean paid, UUID riderId,
                       Instant statusChangedAt, Instant observedAt, boolean liveOffer, int expiredOffers) {
    }
}
