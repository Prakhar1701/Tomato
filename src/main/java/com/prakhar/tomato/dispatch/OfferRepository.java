package com.prakhar.tomato.dispatch;

import com.prakhar.tomato.dispatch.dto.RiderOffersResponse.Offer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public class OfferRepository {
    private final JdbcTemplate jdbc;

    public OfferRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Offer> list(UUID riderId) {
        return jdbc.query("""
                SELECT f.id, f.order_id FROM rider_offers f
                JOIN orders o ON o.id = f.order_id
                WHERE f.rider_id = ? AND f.state = 'PENDING' AND f.expires_at > clock_timestamp()
                  AND o.status = 'READY' AND o.assigned_rider_id IS NULL
                ORDER BY f.offered_at, f.id
                """, (rs, i) -> new Offer(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)), riderId);
    }

    public UUID openOrderId(UUID riderId, UUID offerId) {
        var row = jdbc.query("""
                SELECT order_id, state, expires_at <= clock_timestamp() AS expired
                FROM rider_offers WHERE id = ? AND rider_id = ?
                """, (rs, i) -> new OwnedOffer(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getBoolean(3)), offerId, riderId).stream().findFirst().orElseThrow(OfferException::missing);
        if (row.state().equals("EXPIRED") || (row.state().equals("PENDING") && row.expired())) {
            throw OfferException.conflict("OFFER_EXPIRED", "The offer expired");
        }
        if (!row.state().equals("PENDING")) {
            throw OfferException.conflict("OFFER_CLOSED", "The offer is no longer open");
        }
        return row.orderId();
    }

    public void expire(UUID orderId) {
        jdbc.update("""
                UPDATE rider_offers SET state = 'EXPIRED'
                WHERE order_id = ? AND state = 'PENDING' AND expires_at <= clock_timestamp()
                """, orderId);
    }

    public boolean pending(UUID orderId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM rider_offers WHERE order_id = ? AND state = 'PENDING')
                """, Boolean.class, orderId));
    }

    public void create(UUID orderId, UUID riderId) {
        jdbc.update("INSERT INTO rider_offers (id, order_id, rider_id) VALUES (?, ?, ?)",
                UUID.randomUUID(), orderId, riderId);
    }

    public void accept(UUID orderId, UUID riderId, UUID offerId) {
        // Check wall-clock time again AFTER all lock waits, even if the worker has not run.
        int changed = jdbc.update("""
                UPDATE rider_offers SET state = 'ACCEPTED'
                WHERE id = ? AND order_id = ? AND rider_id = ? AND state = 'PENDING'
                  AND expires_at > clock_timestamp()
                """, offerId, orderId, riderId);
        if (changed != 1) {
            throw OfferException.conflict("OFFER_EXPIRED", "The offer expired");
        }
    }

    private record OwnedOffer(UUID orderId, String state, boolean expired) {
    }
}
