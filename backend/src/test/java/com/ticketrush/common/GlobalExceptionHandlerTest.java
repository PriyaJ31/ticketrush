package com.ticketrush.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

/** The frontend relies on this difference to decide whether to keep an Idempotency-Key. */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(Clock.systemUTC());

    private ResponseEntity<Object> handle(ApiException ex) {
        return handler.handleApiException(ex, new MockHttpServletRequest("POST", "/api/bookings"));
    }

    @Test
    void aRequestStillInProgressIsA409WithRetryAfter() {
        ResponseEntity<Object> response = handle(new RequestInProgressException("still running"));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("1");
    }

    @Test
    void anOrdinaryConflictHasNoRetryAfter() {
        ResponseEntity<Object> response = handle(new ConflictException("seat taken"));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getHeaders().getFirst("Retry-After")).isNull();
    }
}
