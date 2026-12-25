CREATE TABLE actors
(
    id         UUID PRIMARY KEY,
    role       VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT actors_role_check CHECK (
        role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')
        )
);
