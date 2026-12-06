package com.ticketrush.booking;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record BookingRequest(
        @NotNull Long eventId,
        @NotEmpty @Size(max = BookingRequest.MAX_SEATS) List<@NotNull Long> seatIds) {

    /** Cap per booking: stops one user from buying up a whole venue in a single request. */
    public static final int MAX_SEATS = 6;
}
