package com.ticketrush.waitingroom;

import com.ticketrush.auth.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events/{eventId}/waiting-room")
public class WaitingRoomController {

    private final WaitingRoomService waitingRoomService;

    public WaitingRoomController(WaitingRoomService waitingRoomService) {
        this.waitingRoomService = waitingRoomService;
    }

    @PostMapping
    public WaitingRoomStatusResponse join(@AuthenticationPrincipal Jwt jwt, @PathVariable Long eventId) {
        return waitingRoomService.join(CurrentUser.id(jwt), eventId);
    }

    @GetMapping
    public WaitingRoomStatusResponse status(@AuthenticationPrincipal Jwt jwt, @PathVariable Long eventId) {
        return waitingRoomService.status(CurrentUser.id(jwt), eventId);
    }
}
