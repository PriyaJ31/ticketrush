package com.ticketrush.seat;

/** Persisted seat states. "Held" is not here on purpose: holds live only in Redis (Phase 3). */
public enum SeatStatus {
    AVAILABLE,
    BOOKED
}
