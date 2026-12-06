package com.ticketrush.seat;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketrush.TestcontainersConfiguration;
import com.ticketrush.event.Event;
import com.ticketrush.event.EventRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/** Covers EventService and SeatService through the public read endpoints (no token sent on purpose). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class EventSeatApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private EventRepository eventRepository;
    @Autowired
    private SeatRepository seatRepository;

    private Event createEventWithSeats(String name) {
        Event event = eventRepository.save(new Event(name, "Test Hall", "desc",
                Instant.now().plusSeconds(86_400), Instant.now()));
        // Saved out of order on purpose, to prove the API sorts them.
        seatRepository.save(new Seat(event.getId(), "B", 1, 5_000));
        seatRepository.save(new Seat(event.getId(), "A", 2, 9_000));
        seatRepository.save(new Seat(event.getId(), "A", 1, 9_000));
        return event;
    }

    @Test
    void eventListIsPublicAndIncludesCreatedEvent() throws Exception {
        String name = "List test " + UUID.randomUUID();
        createEventWithSeats(name);

        mockMvc.perform(get("/api/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", hasItem(name)));
    }

    @Test
    void getEventReturnsDetails() throws Exception {
        Event event = createEventWithSeats("Detail test " + UUID.randomUUID());

        mockMvc.perform(get("/api/events/{id}", event.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(event.getId()))
                .andExpect(jsonPath("$.venue").value("Test Hall"))
                .andExpect(jsonPath("$.startsAt").exists());
    }

    @Test
    void unknownEventReturns404InTheStandardShape() throws Exception {
        mockMvc.perform(get("/api/events/{id}", 999_999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Event 999999999 not found"))
                .andExpect(jsonPath("$.fieldErrors").isArray());
    }

    @Test
    void nonNumericEventIdReturns400() throws Exception {
        mockMvc.perform(get("/api/events/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void seatsAreSortedAvailableAndDoNotLeakInternals() throws Exception {
        Event event = createEventWithSeats("Seat test " + UUID.randomUUID());

        mockMvc.perform(get("/api/events/{id}/seats", event.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].row").value("A"))
                .andExpect(jsonPath("$[0].number").value(1))
                .andExpect(jsonPath("$[1].number").value(2))
                .andExpect(jsonPath("$[2].row").value("B"))
                .andExpect(jsonPath("$[0].status").value("AVAILABLE"))
                .andExpect(jsonPath("$[0].priceCents").value(9_000))
                .andExpect(jsonPath("$[0].version").doesNotExist())
                .andExpect(jsonPath("$[0].eventId").doesNotExist());
    }

    @Test
    void seatsOfUnknownEventReturn404() throws Exception {
        mockMvc.perform(get("/api/events/{id}/seats", 999_999_999L))
                .andExpect(status().isNotFound());
    }
}
