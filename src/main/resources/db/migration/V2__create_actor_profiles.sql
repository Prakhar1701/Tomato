CREATE TABLE rider_profiles
(
    actor_id          UUID PRIMARY KEY REFERENCES actors (id),
    capacity          INTEGER          NOT NULL CHECK (capacity > 0),
    initial_latitude  DOUBLE PRECISION NOT NULL CHECK (initial_latitude BETWEEN -90 AND 90),
    initial_longitude DOUBLE PRECISION NOT NULL CHECK (initial_longitude BETWEEN -180 AND 180)
);

CREATE TABLE restaurant_profiles
(
    actor_id  UUID PRIMARY KEY REFERENCES actors (id),
    latitude  DOUBLE PRECISION NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    longitude DOUBLE PRECISION NOT NULL CHECK (longitude BETWEEN -180 AND 180)
);
