package com.ticketrush.seat;

public record SeatResponse(Long id, String row, int number, int priceCents, SeatStatus status) {

    static SeatResponse from(Seat seat) {
        return new SeatResponse(seat.getId(), seat.getRowLabel(), seat.getSeatNumber(),
                seat.getPriceCents(), seat.getStatus());
    }
}
