package com.ticketrush.common;

import java.time.Instant;
import java.util.List;

/** The one JSON shape returned for every error. {@code fieldErrors} is always present, possibly empty. */
public record ErrorResponse(
        Instant timestamp,
        int status,
        String error,
        String message,
        String path,
        List<FieldError> fieldErrors) {

    public record FieldError(String field, String message) {
    }
}
