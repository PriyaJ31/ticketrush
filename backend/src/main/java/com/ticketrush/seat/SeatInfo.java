package com.ticketrush.seat;

/** Seat details handed to other features (booking) so they never touch the Seat entity. */
public record SeatInfo(Long seatId, String row, int number, int priceCents) {

    static SeatInfo from(Seat seat) {
        return new SeatInfo(seat.getId(), seat.getRowLabel(), seat.getSeatNumber(), seat.getPriceCents());
    }
}
