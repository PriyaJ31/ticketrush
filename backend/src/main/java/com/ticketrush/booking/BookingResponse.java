package com.ticketrush.booking;

import com.ticketrush.seat.SeatInfo;
import java.time.Instant;
import java.util.List;

public record BookingResponse(Long id, Long eventId, BookingStatus status, int totalCents, Long paymentId,
                              Instant createdAt, List<Item> seats) {

    /** One seat in the booking, with the price actually paid. */
    public record Item(Long seatId, String row, int number, int priceCents) {
    }

    static BookingResponse of(Booking booking, List<Item> items) {
        return new BookingResponse(booking.getId(), booking.getEventId(), booking.getStatus(),
                booking.getTotalCents(), booking.getPaymentId(), booking.getCreatedAt(), items);
    }

    static Item item(SeatInfo seat, int pricePaidCents) {
        return new Item(seat.seatId(), seat.row(), seat.number(), pricePaidCents);
    }
}
