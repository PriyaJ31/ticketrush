package com.ticketrush.common;

import org.springframework.http.HttpStatus;

/** A stored error answer being replayed for a repeated Idempotency-Key. Same status and message as the original. */
public class ReplayedErrorException extends ApiException {

    public ReplayedErrorException(HttpStatus status, String message) {
        super(status, message);
    }
}
