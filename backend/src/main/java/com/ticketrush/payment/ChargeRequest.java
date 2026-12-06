package com.ticketrush.payment;

/** What we send to the provider. The payment method is an opaque token, never a card number. */
public record ChargeRequest(String idempotencyKey, int amountCents, String paymentMethod) {
}
