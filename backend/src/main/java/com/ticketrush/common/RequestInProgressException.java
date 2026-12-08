package com.ticketrush.common;

/**
 * 409 for "your earlier request is still running". Sent with a Retry-After header, which tells clients apart from a
 * final 409: here they must keep the same Idempotency-Key and try again.
 */
public class RequestInProgressException extends ConflictException {

    public RequestInProgressException(String message) {
        super(message);
    }
}
