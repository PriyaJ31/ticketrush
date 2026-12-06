package com.ticketrush.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestEvent;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** BookingService, BookingWriter and the hold check, end to end through HTTP. */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestFixtures.class})
class BookingIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TestFixtures fixtures;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private JdbcTemplate jdbc;

    private void hold(TestUser user, TestEvent event, int seatIndex) throws Exception {
        mockMvc.perform(post("/api/events/" + event.id() + "/seats/" + event.seatId(seatIndex) + "/hold")
                .header("Authorization", user.bearer())).andExpect(status().isOk());
    }

    private ResultActions book(TestUser user, Long eventId, Long... seatIds) throws Exception {
        String ids = List.of(seatIds).stream().map(String::valueOf).collect(Collectors.joining(","));
        return mockMvc.perform(post("/api/bookings").header("Authorization", user.bearer())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":" + eventId + ",\"seatIds\":[" + ids + "]}"));
    }

    private String holdKey(TestEvent event, int seatIndex) {
        return "seat:" + event.id() + ":" + event.seatId(seatIndex);
    }

    @Test
    void holdThenBookConfirmsAndClearsTheHold() throws Exception {
        TestEvent event = fixtures.newEvent(3);
        TestUser user = fixtures.newUser();
        hold(user, event, 0);
        hold(user, event, 1);

        book(user, event.id(), event.seatId(0), event.seatId(1))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.totalCents").value(10_000))
                .andExpect(jsonPath("$.seats", hasSize(2)))
                .andExpect(jsonPath("$.seats[0].row").value("A"))
                .andExpect(jsonPath("$.seats[0].number").value(1));

        assertThat(redis.hasKey(holdKey(event, 0))).isFalse();
        assertThat(redis.hasKey(holdKey(event, 1))).isFalse();
        mockMvc.perform(get("/api/events/{id}/seats", event.id()))
                .andExpect(jsonPath("$[0].status").value("BOOKED"))
                .andExpect(jsonPath("$[1].status").value("BOOKED"))
                .andExpect(jsonPath("$[2].status").value("AVAILABLE"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking_seats WHERE event_id = ?",
                Integer.class, event.id())).isEqualTo(2);
    }

    @Test
    void bookingWithoutAHoldIsRejected() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();

        book(user, event.id(), event.seatId(0))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Hold missing")));
    }

    @Test
    void bookingASeatHeldBySomeoneElseIsRejected() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser owner = fixtures.newUser();
        TestUser thief = fixtures.newUser();
        hold(owner, event, 0);

        book(thief, event.id(), event.seatId(0)).andExpect(status().isConflict());

        assertThat(redis.hasKey(holdKey(event, 0))).as("owner's hold untouched").isTrue();
    }

    @Test
    void expiredHoldCannotBeBookedAndTheSeatGoesToTheNextUser() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser slow = fixtures.newUser();
        TestUser quick = fixtures.newUser();
        hold(slow, event, 0);
        redis.delete(holdKey(event, 0)); // what Redis does when the 10 minutes run out

        hold(quick, event, 0);
        book(quick, event.id(), event.seatId(0)).andExpect(status().isCreated());

        book(slow, event.id(), event.seatId(0)).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking_seats WHERE event_id = ?",
                Integer.class, event.id())).isEqualTo(1);
    }

    @Test
    void invalidRequestsReturn400() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();

        mockMvc.perform(post("/api/bookings").header("Authorization", user.bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":" + event.id() + ",\"seatIds\":[]}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/bookings").header("Authorization", user.bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seatIds\":[1]}"))
                .andExpect(status().isBadRequest());
        book(user, event.id(), 1L, 2L, 3L, 4L, 5L, 6L, 7L).andExpect(status().isBadRequest());
        book(user, event.id(), event.seatId(0), event.seatId(0))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("seatIds must not contain duplicates"));
    }

    @Test
    void unknownEventReturns404() throws Exception {
        TestUser user = fixtures.newUser();

        book(user, 999_999_999L, 1L).andExpect(status().isNotFound());
    }

    @Test
    void bookingRequiresAToken() throws Exception {
        mockMvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":1,\"seatIds\":[1]}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/bookings")).andExpect(status().isUnauthorized());
    }

    @Test
    void myBookingsListsOnlyMyOwnWithSeatDetails() throws Exception {
        TestEvent event = fixtures.newEvent(2);
        TestUser alice = fixtures.newUser();
        TestUser bob = fixtures.newUser();
        hold(alice, event, 1);
        book(alice, event.id(), event.seatId(1)).andExpect(status().isCreated());

        mockMvc.perform(get("/api/bookings").header("Authorization", alice.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].eventId").value(event.id()))
                .andExpect(jsonPath("$[0].seats[0].number").value(2))
                .andExpect(jsonPath("$[0].seats[0].priceCents").value(5_000));
        mockMvc.perform(get("/api/bookings").header("Authorization", bob.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void seatFromAnotherEventCannotBeSmuggledIntoABooking() throws Exception {
        TestEvent mine = fixtures.newEvent(1);
        TestEvent other = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        hold(user, other, 0);

        // Holds the seat of event "other", but names event "mine": rejected, and nothing is written.
        book(user, mine.id(), other.seatId(0)).andExpect(status().isConflict());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking_seats WHERE seat_id = ?",
                Integer.class, other.seatId(0))).isZero();
    }
}
