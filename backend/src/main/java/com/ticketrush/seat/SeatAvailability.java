package com.ticketrush.seat;

/** What a client sees on the seat map. HELD is derived from Redis; AVAILABLE and BOOKED from Postgres. */
public enum SeatAvailability {
    AVAILABLE,
    HELD,
    BOOKED
}
