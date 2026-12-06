package com.ticketrush.payment;

import com.ticketrush.common.ApiException;
import org.springframework.http.HttpStatus;

/** 504. NOT final: the outcome is unknown, so the client must be able to retry with the same key. */
public class PaymentTimeoutException extends ApiException {

    public PaymentTimeoutException() {
        super(HttpStatus.GATEWAY_TIMEOUT, "The payment provider did not respond, so the payment status is unknown. "
                + "Retry with the same Idempotency-Key: you will not be charged twice.");
    }
}
