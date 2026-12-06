package com.ticketrush.payment;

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
@Table(name = "payments")
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private String idempotencyKey;

    @Column(name = "amount_cents", nullable = false, updatable = false)
    private int amountCents;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus status;

    @Column(name = "provider_reference")
    private String providerReference;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Payment() {
        // required by JPA
    }

    public Payment(Long userId, String idempotencyKey, int amountCents, Instant now) {
        this.userId = userId;
        this.idempotencyKey = idempotencyKey;
        this.amountCents = amountCents;
        this.status = PaymentStatus.PENDING;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void markSucceeded(String providerReference, Instant now) {
        change(PaymentStatus.SUCCEEDED, now);
        this.providerReference = providerReference;
        this.failureReason = null;
    }

    public void markDeclined(String reason, Instant now) {
        change(PaymentStatus.DECLINED, now);
        this.failureReason = reason;
    }

    public void markTimedOut(Instant now) {
        change(PaymentStatus.TIMED_OUT, now);
    }

    public void markRefunded(Instant now) {
        change(PaymentStatus.REFUNDED, now);
    }

    public void markRefundFailed(Instant now) {
        change(PaymentStatus.REFUND_FAILED, now);
    }

    private void change(PaymentStatus newStatus, Instant now) {
        this.status = newStatus;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public int getAmountCents() {
        return amountCents;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public String getProviderReference() {
        return providerReference;
    }

    public String getFailureReason() {
        return failureReason;
    }
}
