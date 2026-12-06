package com.ticketrush.booking;

import com.ticketrush.auth.CurrentUser;
import com.ticketrush.payment.IdempotentResult;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/bookings")
public class BookingController {

    private final BookingService bookingService;

    public BookingController(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    /** Idempotent: send a fresh Idempotency-Key per purchase and reuse it for every retry of that purchase. */
    @PostMapping
    public ResponseEntity<BookingResponse> create(@AuthenticationPrincipal Jwt jwt,
                                                  @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                  @Valid @RequestBody BookingRequest request) {
        IdempotentResult<BookingResponse> result =
                bookingService.createBooking(CurrentUser.id(jwt), idempotencyKey, request);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(result.status());
        if (result.replayed()) {
            response.header("Idempotent-Replayed", "true");
        }
        return response.body(result.body());
    }

    @GetMapping
    public List<BookingResponse> mine(@AuthenticationPrincipal Jwt jwt) {
        return bookingService.listMine(CurrentUser.id(jwt));
    }
}
