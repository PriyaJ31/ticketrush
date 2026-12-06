package com.ticketrush.payment;

import com.ticketrush.common.ApiException;
import org.springframework.http.HttpStatus;

/** 402. A final answer: retrying the same key will not change it, so it is stored and replayed. */
public class PaymentDeclinedException extends ApiException {

    public PaymentDeclinedException(String reason) {
        super(HttpStatus.PAYMENT_REQUIRED, "Payment declined: " + reason);
    }

    @Override
    public boolean isReplayable() {
        return true;
    }
}
