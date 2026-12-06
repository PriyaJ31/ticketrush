package com.ticketrush.common;

import org.springframework.http.HttpStatus;

/** Base class for errors the API reports to clients on purpose, each tied to an HTTP status. */
public abstract class ApiException extends RuntimeException {

    private final HttpStatus status;

    protected ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }

    /**
     * True if this error is a FINAL answer that may be stored and replayed for the same Idempotency-Key.
     * False (the default) means the client may retry with the same key and get a fresh attempt.
     */
    public boolean isReplayable() {
        return false;
    }
}
