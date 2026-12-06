package com.ticketrush.common;

import com.ticketrush.event.Event;
import com.ticketrush.event.EventRepository;
import com.ticketrush.seat.Seat;
import com.ticketrush.seat.SeatRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads demo events and seats at startup, only when app.seed.enabled=true and the database has no events.
 * Safe to leave enabled: it never touches a database that already has data.
 */
@Component
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")
public class DevDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevDataSeeder.class);

    private final EventRepository eventRepository;
    private final SeatRepository seatRepository;
    private final Clock clock;

    public DevDataSeeder(EventRepository eventRepository, SeatRepository seatRepository, Clock clock) {
        this.eventRepository = eventRepository;
        this.seatRepository = seatRepository;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (eventRepository.count() > 0) {
            log.info("Seed skipped: events already exist");
            return;
        }
        Instant now = Instant.now(clock);
        createEvent("Neon Skyline Live", "Riverfront Arena",
                "An evening of synth-pop and light shows.", now.plus(Duration.ofDays(14)), 10, 10, 12_000);
        createEvent("Open Mic Comedy Night", "The Laughing Cellar",
                "Eight comedians, one stage, no filter.", now.plus(Duration.ofDays(7)), 8, 12, 4_500);
        createEvent("Load Test Arena", "Benchmark Hall",
                "500 seats reserved for load testing.", now.plus(Duration.ofDays(30)), 25, 20, 8_000);
    }

    private void createEvent(String name, String venue, String description, Instant startsAt,
                             int rows, int seatsPerRow, int basePriceCents) {
        Event event = eventRepository.save(new Event(name, venue, description, startsAt, Instant.now(clock)));
        List<Seat> seats = new ArrayList<>();
        for (int r = 0; r < rows; r++) {
            // Rows A, B, C...; the front 20% of rows cost 50% more.
            String rowLabel = String.valueOf((char) ('A' + r));
            int price = r < rows / 5 ? basePriceCents * 3 / 2 : basePriceCents;
            for (int n = 1; n <= seatsPerRow; n++) {
                seats.add(new Seat(event.getId(), rowLabel, n, price));
            }
        }
        seatRepository.saveAll(seats);
        log.info("Seeded event '{}' with {} seats", name, seats.size());
    }
}
