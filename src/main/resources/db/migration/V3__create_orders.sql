CREATE TABLE orders
(
    id                  UUID PRIMARY KEY,
    customer_id         UUID             NOT NULL REFERENCES actors (id),
    restaurant_id       UUID             NOT NULL REFERENCES restaurant_profiles (actor_id),
    status              VARCHAR(20)      NOT NULL DEFAULT 'PLACED',
    total               NUMERIC(12, 2)   NOT NULL CHECK (total > 0),
    delivery_latitude   DOUBLE PRECISION NOT NULL CHECK (delivery_latitude BETWEEN -90 AND 90),
    delivery_longitude  DOUBLE PRECISION NOT NULL CHECK (delivery_longitude BETWEEN -180 AND 180),
    created_at          TIMESTAMPTZ      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    idempotency_key     VARCHAR(128)     NOT NULL,
    request_fingerprint VARCHAR(64)      NOT NULL,

    CONSTRAINT orders_status_check CHECK (
        status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED', 'CANCELLED')
        ),
    CONSTRAINT orders_customer_idempotency_unique UNIQUE (customer_id, idempotency_key)
);
