CREATE TABLE payment_events
(
    event_id    VARCHAR(128) PRIMARY KEY,
    event_type  VARCHAR(40)    NOT NULL CHECK (event_type = 'payment.succeeded'),
    order_id    UUID           NOT NULL REFERENCES orders (id),
    amount      NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    received_at TIMESTAMPTZ    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX payment_events_order_idx ON payment_events (order_id);
