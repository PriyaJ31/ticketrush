package com.ticketrush.payment;

/** What other features see of a payment, so they never touch the entity. */
public record PaymentSummary(Long id, PaymentStatus status, int amountCents, String failureReason) {

    static PaymentSummary from(Payment payment) {
        return new PaymentSummary(payment.getId(), payment.getStatus(), payment.getAmountCents(),
                payment.getFailureReason());
    }
}
