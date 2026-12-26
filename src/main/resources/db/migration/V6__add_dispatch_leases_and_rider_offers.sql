-- Existing unprocessed READY jobs become due immediately.
ALTER TABLE dispatch_jobs
    ADD COLUMN next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp(),
    ADD COLUMN claim_token     UUID;

DROP INDEX dispatch_jobs_pending_idx;
CREATE INDEX dispatch_jobs_due_idx ON dispatch_jobs (next_attempt_at, order_id)
    WHERE processed_at IS NULL;

CREATE TABLE rider_offers
(
    id         UUID PRIMARY KEY,
    order_id   UUID        NOT NULL REFERENCES orders (id),
    rider_id   UUID        NOT NULL REFERENCES rider_profiles (actor_id),
    state      VARCHAR(12) NOT NULL DEFAULT 'PENDING'
        CHECK (state IN ('PENDING', 'ACCEPTED', 'EXPIRED', 'CANCELLED')),
    offered_at TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp(),
    expires_at TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp() + INTERVAL '30 seconds',
    CHECK (expires_at > offered_at)
);

-- Close a timed-out offer before inserting a replacement. Retain accepted history.
CREATE UNIQUE INDEX rider_offers_one_winner_idx ON rider_offers (order_id)
    WHERE state IN ('PENDING', 'ACCEPTED');
CREATE INDEX rider_offers_live_idx ON rider_offers (rider_id, expires_at)
    WHERE state = 'PENDING';
CREATE INDEX rider_offers_history_idx ON rider_offers (order_id, rider_id, offered_at DESC);
CREATE INDEX orders_active_rider_idx ON orders (assigned_rider_id)
    WHERE status IN ('READY', 'PICKED_UP') AND assigned_rider_id IS NOT NULL;
