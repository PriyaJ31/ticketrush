package com.ticketrush.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "bookings")
public class Booking {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "event_id", nullable = false, updatable = false)
    private Long eventId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private BookingStatus status;

    @Column(name = "total_cents", nullable = false)
    private int totalCents;

    /** The payment that funded this booking. Null only for bookings made before payments existed. */
    @Column(name = "payment_id", updatable = false)
    private Long paymentId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Booking() {
        // required by JPA
    }

    public Booking(Long userId, Long eventId, Long paymentId, int totalCents, Instant createdAt) {
        this.userId = userId;
        this.eventId = eventId;
        this.paymentId = paymentId;
        this.status = BookingStatus.CONFIRMED;
        this.totalCents = totalCents;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public Long getPaymentId() {
        return paymentId;
    }

    public Long getEventId() {
        return eventId;
    }

    public BookingStatus getStatus() {
        return status;
    }

    public int getTotalCents() {
        return totalCents;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
