package com.ticketrush.seat;

import java.time.Instant;

public record HoldResponse(Long eventId, Long seatId, Instant expiresAt) {
}
