package com.ticketrush.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketrush.TestcontainersConfiguration;
import com.ticketrush.event.EventRepository;
import com.ticketrush.seat.SeatRepository;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

/** Runs inside a transaction that is rolled back, so other tests' data is never really deleted. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class DevDataSeederTest {

    @Autowired
    private EventRepository eventRepository;
    @Autowired
    private SeatRepository seatRepository;

    @Test
    void seedsThreeEventsOnceAndIsIdempotent() {
        seatRepository.deleteAllInBatch();
        eventRepository.deleteAllInBatch();
        DevDataSeeder seeder = new DevDataSeeder(eventRepository, seatRepository, Clock.systemUTC());

        seeder.run(null);
        assertThat(eventRepository.count()).isEqualTo(3);
        assertThat(seatRepository.count()).isEqualTo(100 + 96 + 500);

        seeder.run(null); // second run must do nothing
        assertThat(eventRepository.count()).isEqualTo(3);
        assertThat(seatRepository.count()).isEqualTo(696);
    }
}
