ALTER TABLE orders
    ADD COLUMN paid_at TIMESTAMPTZ,
    ADD COLUMN assigned_rider_id UUID REFERENCES rider_profiles (actor_id),
    ADD COLUMN status_changed_at TIMESTAMPTZ;

UPDATE orders
SET status_changed_at = created_at;

ALTER TABLE orders
    ALTER COLUMN status_changed_at SET DEFAULT CURRENT_TIMESTAMP,
ALTER
COLUMN status_changed_at SET NOT NULL,
    ADD CONSTRAINT orders_payment_required CHECK (
        status NOT IN ('ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED') OR paid_at IS NOT NULL
    ),
    ADD CONSTRAINT orders_delivery_requires_rider CHECK (
        status NOT IN ('PICKED_UP', 'DELIVERED') OR assigned_rider_id IS NOT NULL
    );

CREATE TABLE dispatch_jobs
(
    order_id     UUID PRIMARY KEY REFERENCES orders (id),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processed_at TIMESTAMPTZ
);

CREATE INDEX dispatch_jobs_pending_idx ON dispatch_jobs (created_at) WHERE processed_at IS NULL;
