package com.ticketrush.event;

import java.time.Instant;

public record EventResponse(Long id, String name, String venue, String description, Instant startsAt) {

    static EventResponse from(Event event) {
        return new EventResponse(event.getId(), event.getName(), event.getVenue(),
                event.getDescription(), event.getStartsAt());
    }
}
