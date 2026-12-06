package com.ticketrush.payment;

public enum PaymentStatus {
    /** Row created; the provider has not been asked yet (or we crashed before it answered). */
    PENDING,
    SUCCEEDED,
    DECLINED,
    /** The provider did not answer. Money may or may not have moved. Resolved by retrying with the same key. */
    TIMED_OUT,
    /** Charged, then refunded because the booking could not be completed. */
    REFUNDED,
    /** Charged, booking failed, and the refund call also failed. Needs a human or a reconciliation job. */
    REFUND_FAILED
}
