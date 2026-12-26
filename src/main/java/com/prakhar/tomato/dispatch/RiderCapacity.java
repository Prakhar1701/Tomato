package com.prakhar.tomato.dispatch;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class RiderCapacity {
    // A live offer holds one place until acceptance, cancellation or expiry.
    private static final String LOAD = """
            (SELECT count(*) FROM orders o
             WHERE o.assigned_rider_id = r.actor_id AND o.status IN ('READY','PICKED_UP'))
            +
            (SELECT count(*) FROM rider_offers f
             WHERE f.rider_id = r.actor_id AND f.state = 'PENDING'
               AND f.expires_at > statement_timestamp())
            """;
    private final JdbcTemplate jdbc;

    public RiderCapacity(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UUID> choose(UUID orderId, List<UUID> nearestFirst) {
        if (nearestFirst.isEmpty()) return Optional.empty();

        // Preserve Redis distance order without a database round trip per rider.
        // An untried rider wins first. After a complete pass, rotate oldest first.
        String sql = """
                SELECT r.actor_id
                FROM unnest(CAST(? AS uuid[])) WITH ORDINALITY AS c(id, distance_rank)
                JOIN rider_profiles r ON r.actor_id = c.id
                LEFT JOIN LATERAL (
                    SELECT max(f.expires_at) AS last_expiry
                    FROM rider_offers f WHERE f.order_id = ? AND f.rider_id = r.actor_id
                ) history ON true
                WHERE (history.last_expiry IS NULL
                       OR history.last_expiry <= statement_timestamp() - INTERVAL '5 seconds')
                  AND r.capacity > (
                """ + LOAD + """
                )
                ORDER BY history.last_expiry ASC NULLS FIRST, c.distance_rank
                LIMIT 1
                """;
        return jdbc.queryForList(sql, UUID.class, nearestFirst.toArray(UUID[]::new), orderId)
                .stream().findFirst();
    }

    // Call only after locking the order. All increases in this rider's load take this lock.
    public int lockAndCountFree(UUID riderId) {
        Integer capacity = jdbc.queryForObject("""
                SELECT capacity FROM rider_profiles WHERE actor_id = ? FOR NO KEY UPDATE
                """, Integer.class, riderId);
        // Separate READ COMMITTED statement sees the winner if the lock had to wait.
        Integer used = jdbc.queryForObject("SELECT (" + LOAD
                + ") FROM rider_profiles r WHERE r.actor_id = ?", Integer.class, riderId);
        return capacity - used;
    }
}
