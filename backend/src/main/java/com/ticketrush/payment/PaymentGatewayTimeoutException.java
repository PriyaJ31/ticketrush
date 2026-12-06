package com.ticketrush.payment;

/** The provider did not answer in time. Money may or may not have moved: the outcome is UNKNOWN. */
public class PaymentGatewayTimeoutException extends RuntimeException {

    public PaymentGatewayTimeoutException(String message) {
        super(message);
    }
}
