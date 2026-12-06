CREATE TABLE users (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email         VARCHAR(255) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    full_name     VARCHAR(100) NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_users_email UNIQUE (email),
    -- The service lowercases emails; this stops a bug there from creating duplicate accounts.
    CONSTRAINT ck_users_email_lowercase CHECK (email = lower(email))
);

CREATE TABLE events (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name        VARCHAR(200) NOT NULL,
    venue       VARCHAR(200) NOT NULL,
    description TEXT,
    starts_at   TIMESTAMPTZ  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE seats (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id    BIGINT      NOT NULL REFERENCES events (id),
    row_label   VARCHAR(5)  NOT NULL,
    seat_number INT         NOT NULL,
    price_cents INT         NOT NULL,
    -- AVAILABLE or BOOKED only. "Held" lives in Redis and is overlaid on top of this in Phase 3.
    status      VARCHAR(20) NOT NULL DEFAULT 'AVAILABLE',
    -- Optimistic-locking counter, incremented by Hibernate on every update (used in Phase 3).
    version     BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT uq_seats_event_row_number UNIQUE (event_id, row_label, seat_number),
    CONSTRAINT ck_seats_price CHECK (price_cents >= 0),
    CONSTRAINT ck_seats_status CHECK (status IN ('AVAILABLE', 'BOOKED'))
);
