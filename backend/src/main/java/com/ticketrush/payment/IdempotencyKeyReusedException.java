package com.ticketrush.payment;

import com.ticketrush.common.ApiException;
import org.springframework.http.HttpStatus;

/** 422. The same Idempotency-Key was sent with a different request, which is almost certainly a client bug. */
public class IdempotencyKeyReusedException extends ApiException {

    public IdempotencyKeyReusedException() {
        super(HttpStatus.UNPROCESSABLE_CONTENT,
                "This Idempotency-Key was already used with a different request. Use a new key for a new request.");
    }
}
