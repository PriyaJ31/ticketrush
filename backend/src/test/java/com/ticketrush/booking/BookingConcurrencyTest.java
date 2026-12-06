package com.ticketrush.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.ticketrush.Concurrently;
import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestEvent;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import com.ticketrush.common.ConflictException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The tests that matter most: many threads race for the same seats and the invariant must hold.
 * Each test uses a brand-new event, so counts are exact.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestFixtures.class})
class BookingConcurrencyTest {

    private static final int CONTENDERS = 120;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TestFixtures fixtures;
    @Autowired
    private BookingWriter bookingWriter;
    @Autowired
    private JdbcTemplate jdbc;

    private int httpStatus(String url, TestUser user, String body) throws Exception {
        return mockMvc.perform(post(url).header("Authorization", user.bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse().getStatus();
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    @Test
    void oneHundredUsersRaceToHoldOneSeatAndExactlyOneWins() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        List<TestUser> users = fixtures.newUsers(100);
        String url = "/api/events/" + event.id() + "/seats/" + event.seatId(0) + "/hold";

        List<Integer> statuses = Concurrently.run(users.size(), i -> () -> httpStatus(url, users.get(i), ""));

        assertThat(statuses.stream().filter(s -> s == 200)).as("holds granted").hasSize(1);
        assertThat(statuses.stream().filter(s -> s == 409)).as("holds refused").hasSize(99);
    }

    @Test
    void databaseAloneAllowsExactlyOneBookingEvenWithRedisBypassed() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        List<TestUser> users = fixtures.newUsers(CONTENDERS);
        Long seatId = event.seatId(0);
        List<Long> payments = users.stream().map(u -> fixtures.newPayment(u, 5_000)).toList();

        // BookingWriter never consults Redis, so all 120 threads reach the database for the same seat.
        List<Boolean> won = Concurrently.run(CONTENDERS, i -> () -> {
            try {
                bookingWriter.book(users.get(i).id(), event.id(), List.of(seatId), payments.get(i));
                return true;
            } catch (ConflictException e) {
                return false;
            }
        });

        assertThat(won.stream().filter(w -> w)).as("successful bookings").hasSize(1);
        assertThat(count("SELECT count(*) FROM booking_seats WHERE seat_id = ?", seatId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM bookings WHERE event_id = ?", event.id()))
                .as("losers left no orphan booking rows").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM seats WHERE id = ?", String.class, seatId))
                .isEqualTo("BOOKED");
        assertThat(jdbc.queryForObject("SELECT version FROM seats WHERE id = ?", Long.class, seatId))
                .as("seat updated exactly once").isEqualTo(1L);
    }

    @Test
    void oneHundredUsersRunTheFullHoldAndBookFlowForOneSeat() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        List<TestUser> users = fixtures.newUsers(100);
        Long seatId = event.seatId(0);
        String holdUrl = "/api/events/" + event.id() + "/seats/" + seatId + "/hold";
        String bookBody = "{\"eventId\":" + event.id() + ",\"seatIds\":[" + seatId + "]}";

        // Each thread tries to hold, and books only if its hold was granted.
        List<Integer> bookingStatuses = Concurrently.run(users.size(), i -> () -> {
            if (httpStatus(holdUrl, users.get(i), "") != 200) {
                return 0; // never got the hold, did not try to book
            }
            return httpStatus("/api/bookings", users.get(i), bookBody);
        });

        assertThat(bookingStatuses.stream().filter(s -> s == 201)).as("bookings created").hasSize(1);
        assertThat(count("SELECT count(*) FROM booking_seats WHERE seat_id = ?", seatId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM bookings WHERE event_id = ?", event.id())).isEqualTo(1);
    }

    @Test
    void overlappingMultiSeatBookingsAreAllOrNothing() throws Exception {
        int seatCount = 10;
        TestEvent event = fixtures.newEvent(seatCount);
        List<TestUser> users = fixtures.newUsers(60);
        List<Long> payments = users.stream().map(u -> fixtures.newPayment(u, 10_000)).toList();

        // User i books the neighbouring pair (i % 9, i % 9 + 1), so adjacent pairs share a seat.
        List<Boolean> won = Concurrently.run(users.size(), i -> () -> {
            int first = i % (seatCount - 1);
            try {
                bookingWriter.book(users.get(i).id(), event.id(),
                        List.of(event.seatId(first), event.seatId(first + 1)), payments.get(i));
                return true;
            } catch (ConflictException e) {
                return false;
            }
        });

        int bookings = count("SELECT count(*) FROM bookings WHERE event_id = ?", event.id());
        int bookedRows = count("SELECT count(*) FROM booking_seats WHERE event_id = ?", event.id());
        assertThat(won.stream().filter(w -> w).count()).isEqualTo(bookings).isPositive();
        assertThat(bookedRows).as("every booking owns exactly two seats, never one").isEqualTo(bookings * 2);
        assertThat(count("""
                SELECT count(*) FROM (SELECT seat_id FROM booking_seats WHERE event_id = ?
                                      GROUP BY seat_id HAVING count(*) > 1) dup""", event.id()))
                .as("seats appearing in two bookings").isZero();
        assertThat(count("SELECT count(*) FROM seats WHERE event_id = ? AND status = 'BOOKED'", event.id()))
                .as("BOOKED seats match booked rows").isEqualTo(bookedRows);
    }

    @Test
    void usersBookingDifferentSeatsAtTheSameTimeAllSucceed() throws Exception {
        int users = 100;
        TestEvent event = fixtures.newEvent(users);
        List<TestUser> contenders = fixtures.newUsers(users);

        List<Integer> statuses = Concurrently.run(users, i -> () -> {
            Long seatId = event.seatId(i);
            int hold = httpStatus("/api/events/" + event.id() + "/seats/" + seatId + "/hold", contenders.get(i), "");
            if (hold != 200) {
                return hold;
            }
            return httpStatus("/api/bookings", contenders.get(i),
                    "{\"eventId\":" + event.id() + ",\"seatIds\":[" + seatId + "]}");
        });

        // No false conflicts: nobody competed for the same seat, so nobody should lose.
        assertThat(statuses).allMatch(s -> s == 201);
        assertThat(count("SELECT count(*) FROM booking_seats WHERE event_id = ?", event.id())).isEqualTo(users);
    }

    @Test
    void uniqueConstraintAloneRejectsADuplicateSeatEvenWithAllApplicationLogicSkipped() {
        TestEvent event = fixtures.newEvent(1);
        TestEvent otherEvent = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        Long first = insertBooking(user, event);
        Long second = insertBooking(user, event);
        jdbc.update("INSERT INTO booking_seats (booking_id, event_id, seat_id, price_cents) VALUES (?, ?, ?, 5000)",
                first, event.id(), event.seatId(0));

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO booking_seats (booking_id, event_id, seat_id, price_cents) VALUES (?, ?, ?, 5000)",
                second, event.id(), event.seatId(0)))
                .as("same (event, seat) twice")
                .isInstanceOf(DataIntegrityViolationException.class);

        // The composite foreign key also stops a seat from being filed under the wrong event.
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO booking_seats (booking_id, event_id, seat_id, price_cents) VALUES (?, ?, ?, 5000)",
                second, otherEvent.id(), event.seatId(0)))
                .as("seat paired with another event")
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private Long insertBooking(TestUser user, TestEvent event) {
        return jdbc.queryForObject(
                "INSERT INTO bookings (user_id, event_id, total_cents) VALUES (?, ?, 5000) RETURNING id",
                Long.class, user.id(), event.id());
    }
}
