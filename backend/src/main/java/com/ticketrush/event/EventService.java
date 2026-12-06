package com.ticketrush.event;

import com.ticketrush.common.NotFoundException;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class EventService {

    private final EventRepository eventRepository;

    public EventService(EventRepository eventRepository) {
        this.eventRepository = eventRepository;
    }

    public List<EventResponse> listEvents() {
        return eventRepository.findAllByOrderByStartsAtAsc().stream().map(EventResponse::from).toList();
    }

    public EventResponse getEvent(Long id) {
        return eventRepository.findById(id)
                .map(EventResponse::from)
                .orElseThrow(() -> new NotFoundException("Event " + id + " not found"));
    }
}
