package com.ticketrush.seat;

import com.ticketrush.event.EventService;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class SeatService {

    private final SeatRepository seatRepository;
    private final EventService eventService;

    public SeatService(SeatRepository seatRepository, EventService eventService) {
        this.seatRepository = seatRepository;
        this.eventService = eventService;
    }

    public List<SeatResponse> listSeats(Long eventId) {
        eventService.getEvent(eventId); // 404 if the event does not exist
        return seatRepository.findByEventIdOrderByRowLabelAscSeatNumberAsc(eventId).stream()
                .map(SeatResponse::from)
                .toList();
    }
}
