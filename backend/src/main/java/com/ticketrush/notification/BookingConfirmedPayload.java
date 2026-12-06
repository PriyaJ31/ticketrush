package com.ticketrush.notification;

import java.util.List;

/** The JSON body of a BOOKING_CONFIRMED outbox event. */
public record BookingConfirmedPayload(Long bookingId, Long userId, Long eventId, Long paymentId,
                                      List<Long> seatIds, int totalCents) {
}
