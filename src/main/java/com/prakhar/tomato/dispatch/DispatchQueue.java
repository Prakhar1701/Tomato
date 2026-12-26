package com.prakhar.tomato.dispatch;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Service
public class DispatchQueue {
    private final DispatchJobRepository jobs;
    private final JdbcTemplate jdbc;

    public DispatchQueue(DispatchJobRepository jobs, JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.jobs = jobs;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(UUID orderId) {
        jobs.enqueue(orderId);
    }

    // One short transaction. No Redis calls while the selected queue row is locked.
    @Transactional
    public Optional<DispatchClaim> claim() {
        UUID token = UUID.randomUUID();
        return jdbc.query("""
                WITH due AS (
                    SELECT order_id FROM dispatch_jobs
                    WHERE processed_at IS NULL AND next_attempt_at <= statement_timestamp()
                    ORDER BY next_attempt_at, order_id
                    LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE dispatch_jobs j
                SET claim_token = ?, next_attempt_at = clock_timestamp() + INTERVAL '10 seconds'
                FROM due d JOIN orders o ON o.id = d.order_id
                           JOIN restaurant_profiles p ON p.actor_id = o.restaurant_id
                WHERE j.order_id = d.order_id
                RETURNING j.order_id, p.latitude, p.longitude
                """, (rs, row) -> new DispatchClaim(rs.getObject(1, UUID.class), token,
                rs.getDouble(2), rs.getDouble(3)), token).stream().findFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockClaim(DispatchClaim claim) {
        return !jdbc.queryForList("""
                SELECT order_id FROM dispatch_jobs
                WHERE order_id = ? AND claim_token = ? AND processed_at IS NULL
                  AND next_attempt_at > clock_timestamp()
                FOR UPDATE
                """, UUID.class, claim.orderId(), claim.token()).isEmpty();
    }

    // Safe after a failed transaction too. An older worker cannot reschedule a newer claim.
    @Transactional
    public void retry(DispatchClaim claim) {
        jdbc.update("""
                UPDATE dispatch_jobs
                SET claim_token = NULL, next_attempt_at = clock_timestamp() + INTERVAL '1 second'
                WHERE order_id = ? AND claim_token = ? AND processed_at IS NULL
                """, claim.orderId(), claim.token());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void waitForOffer(UUID orderId) {
        int changed = jdbc.update("""
                UPDATE dispatch_jobs j SET claim_token = NULL, next_attempt_at = f.expires_at
                FROM rider_offers f
                WHERE j.order_id = ? AND j.order_id = f.order_id AND f.state = 'PENDING'
                  AND j.processed_at IS NULL
                """, orderId);
        if (changed != 1) throw new IllegalStateException("Expected one pending offer and job");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void finish(UUID orderId) {
        jdbc.update("""
                UPDATE dispatch_jobs SET processed_at = clock_timestamp(), claim_token = NULL
                WHERE order_id = ? AND processed_at IS NULL
                """, orderId);
    }

    // Called with the order row locked in the existing cancellation transaction.
    @Transactional(propagation = Propagation.MANDATORY)
    public void cancel(UUID orderId) {
        finish(orderId);
        jdbc.update("""
                UPDATE rider_offers SET state = 'CANCELLED'
                WHERE order_id = ? AND state = 'PENDING'
                """, orderId);
    }
}
