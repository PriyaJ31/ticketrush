package com.ticketrush.payment;

/**
 * The payment provider as the rest of the app sees it. Implementations MUST be idempotent per
 * {@link ChargeRequest#idempotencyKey()}: repeating a charge with the same key never charges twice.
 */
public interface PaymentGateway {

    /** @throws PaymentGatewayTimeoutException if the provider did not answer in time (outcome unknown) */
    ChargeResult charge(ChargeRequest request);

    /** @throws PaymentGatewayException if the refund could not be completed */
    void refund(String providerReference);
}
