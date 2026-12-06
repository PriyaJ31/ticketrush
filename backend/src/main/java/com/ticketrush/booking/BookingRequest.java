package com.ticketrush.booking;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * @param paymentMethod opaque payment token (for the mock provider: tok_success, tok_decline, tok_timeout);
 *                      optional, in which case the provider's default behaviour applies
 */
public record BookingRequest(
        @NotNull Long eventId,
        @NotEmpty @Size(max = BookingRequest.MAX_SEATS) List<@NotNull Long> seatIds,
        @Size(max = 64) String paymentMethod) {

    /** Cap per booking: stops one user from buying up a whole venue in a single request. */
    public static final int MAX_SEATS = 6;

    /** Canonical text for hashing: the same request always gives the same text, whatever the seat order. */
    public String fingerprint() {
        return eventId + "|" + seatIds.stream().sorted().toList() + "|" + (paymentMethod == null ? "" : paymentMethod);
    }
}
