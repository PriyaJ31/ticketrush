-- Lets booking_seats reference a seat TOGETHER with its event, so the two can never disagree.
ALTER TABLE seats ADD CONSTRAINT uq_seats_event_id_id UNIQUE (event_id, id);

CREATE TABLE bookings (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES users (id),
    event_id    BIGINT      NOT NULL REFERENCES events (id),
    status      VARCHAR(20) NOT NULL DEFAULT 'CONFIRMED',
    total_cents INT         NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_bookings_status CHECK (status IN ('CONFIRMED')),
    CONSTRAINT ck_bookings_total CHECK (total_cents >= 0)
);

CREATE INDEX idx_bookings_user_created ON bookings (user_id, created_at DESC);

CREATE TABLE booking_seats (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    booking_id  BIGINT NOT NULL REFERENCES bookings (id),
    event_id    BIGINT NOT NULL,
    seat_id     BIGINT NOT NULL,
    -- Price paid, copied at booking time so later price changes never rewrite history.
    price_cents INT    NOT NULL,
    CONSTRAINT fk_booking_seats_seat FOREIGN KEY (event_id, seat_id) REFERENCES seats (event_id, id),
    -- THE FINAL SAFETY NET: whatever the application does, one seat can be in only one booking.
    CONSTRAINT uq_booking_seats_event_seat UNIQUE (event_id, seat_id)
);

CREATE INDEX idx_booking_seats_booking ON booking_seats (booking_id);
