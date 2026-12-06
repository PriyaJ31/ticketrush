package com.ticketrush.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One seat inside a booking. The database enforces UNIQUE (event_id, seat_id) on this table. */
@Entity
@Table(name = "booking_seats")
public class BookingSeat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "booking_id", nullable = false, updatable = false)
    private Long bookingId;

    @Column(name = "event_id", nullable = false, updatable = false)
    private Long eventId;

    @Column(name = "seat_id", nullable = false, updatable = false)
    private Long seatId;

    @Column(name = "price_cents", nullable = false, updatable = false)
    private int priceCents;

    protected BookingSeat() {
        // required by JPA
    }

    public BookingSeat(Long bookingId, Long eventId, Long seatId, int priceCents) {
        this.bookingId = bookingId;
        this.eventId = eventId;
        this.seatId = seatId;
        this.priceCents = priceCents;
    }

    public Long getBookingId() {
        return bookingId;
    }

    public Long getSeatId() {
        return seatId;
    }

    public int getPriceCents() {
        return priceCents;
    }
}
