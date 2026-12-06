package com.ticketrush.seat;

import java.time.Instant;

/**
 * Broadcast to WebSocket clients when a seat changes. {@code expiresAt} is set only for HELD: clients put the seat
 * back to AVAILABLE themselves when it passes, because hold expiry (done by Redis) is not announced.
 */
public record SeatUpdateMessage(Long eventId, Long seatId, SeatAvailability status, Instant expiresAt) {
}
