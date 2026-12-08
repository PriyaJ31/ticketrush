package com.ticketrush.waitingroom;

import com.ticketrush.common.ApiException;
import org.springframework.http.HttpStatus;

public class NotAdmittedException extends ApiException {

    public NotAdmittedException(Long eventId) {
        super(HttpStatus.FORBIDDEN, "Join the waiting room first: POST /api/events/" + eventId
                + "/waiting-room, then wait until your status is ADMITTED");
    }
}
