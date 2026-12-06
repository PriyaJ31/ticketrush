package com.ticketrush.seat;

import com.ticketrush.auth.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events/{eventId}/seats/{seatId}/hold")
public class SeatHoldController {

    private final SeatHoldService seatHoldService;

    public SeatHoldController(SeatHoldService seatHoldService) {
        this.seatHoldService = seatHoldService;
    }

    @PostMapping
    public HoldResponse hold(@AuthenticationPrincipal Jwt jwt, @PathVariable Long eventId,
                             @PathVariable Long seatId) {
        return seatHoldService.hold(CurrentUser.id(jwt), eventId, seatId);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void release(@AuthenticationPrincipal Jwt jwt, @PathVariable Long eventId,
                        @PathVariable Long seatId) {
        seatHoldService.release(CurrentUser.id(jwt), eventId, seatId);
    }
}
