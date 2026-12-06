package com.ticketrush.seat;

public record SeatResponse(Long id, String row, int number, int priceCents, SeatAvailability status) {

    static SeatResponse from(Seat seat, SeatAvailability availability) {
        return new SeatResponse(seat.getId(), seat.getRowLabel(), seat.getSeatNumber(),
                seat.getPriceCents(), availability);
    }
}
