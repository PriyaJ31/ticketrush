package com.ticketrush.payment;

/** The outcome of an idempotent action: either freshly computed, or replayed from a stored answer. */
public record IdempotentResult<T>(int status, T body, boolean replayed) {
}
