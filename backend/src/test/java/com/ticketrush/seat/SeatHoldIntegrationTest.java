package com.ticketrush.seat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestEvent;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** SeatHoldService, SeatHoldRepository and the seat-map overlay, through HTTP against real Redis and Postgres. */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestFixtures.class})
class SeatHoldIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TestFixtures fixtures;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private SeatRepository seatRepository;

    private static String holdUrl(Long eventId, Long seatId) {
        return "/api/events/" + eventId + "/seats/" + seatId + "/hold";
    }

    @Test
    void holdWritesRedisKeyWithOwnerAndTenMinuteExpiry() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();

        mockMvc.perform(post(holdUrl(event.id(), event.seatId(0))).header("Authorization", user.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seatId").value(event.seatId(0)))
                .andExpect(jsonPath("$.expiresAt").exists());

        String key = "seat:" + event.id() + ":" + event.seatId(0);
        assertThat(redis.opsForValue().get(key)).isEqualTo(String.valueOf(user.id()));
        assertThat(redis.getExpire(key, TimeUnit.SECONDS)).isBetween(590L, 600L);
    }

    @Test
    void secondUserCannotHoldASeatThatIsHeld() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser first = fixtures.newUser();
        TestUser second = fixtures.newUser();
        mockMvc.perform(post(holdUrl(event.id(), event.seatId(0))).header("Authorization", first.bearer()))
                .andExpect(status().isOk());

        mockMvc.perform(post(holdUrl(event.id(), event.seatId(0))).header("Authorization", second.bearer()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Seat is currently held by another user"));
    }

    @Test
    void holdingYourOwnSeatAgainIsHarmless() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post(holdUrl(event.id(), event.seatId(0))).header("Authorization", user.bearer()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.expiresAt").exists());
        }
    }

    @Test
    void holdRequiresAToken() throws Exception {
        TestEvent event = fixtures.newEvent(1);

        mockMvc.perform(post(holdUrl(event.id(), event.seatId(0))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownSeatAndSeatOfAnotherEventReturn404() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestEvent other = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();

        mockMvc.perform(post(holdUrl(event.id(), 999_999_999L)).header("Authorization", user.bearer()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(holdUrl(event.id(), other.seatId(0))).header("Authorization", user.bearer()))
                .andExpect(status().isNotFound());
    }

    @Test
    void bookedSeatCannotBeHeld() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        Seat seat = seatRepository.findById(event.seatId(0)).orElseThrow();
        seat.markBooked();
        seatRepository.save(seat);

        mockMvc.perform(post(holdUrl(event.id(), event.seatId(0))).header("Authorization", user.bearer()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Seat is already booked"));
    }

    @Test
    void ownerCanReleaseAndThenAnotherUserCanHold() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser owner = fixtures.newUser();
        TestUser other = fixtures.newUser();
        mockMvc.perform(post(holdUrl(event.id(), event.seatId(0))).header("Authorization", owner.bearer()))
                .andExpect(status().isOk());

        mockMvc.perform(delete(holdUrl(event.id(), event.seatId(0))).header("Authorization", owner.bearer()))
                .andExpect(status().isNoContent());

        mockMvc.perform(post(holdUrl(event.id(), event.seatId(0))).header("Authorization", other.bearer()))
                .andExpect(status().isOk());
    }

    @Test
    void nonOwnerCannotReleaseAndTheHoldSurvives() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser owner = fixtures.newUser();
        TestUser intruder = fixtures.newUser();
        mockMvc.perform(post(holdUrl(event.id(), event.seatId(0))).header("Authorization", owner.bearer()))
                .andExpect(status().isOk());

        mockMvc.perform(delete(holdUrl(event.id(), event.seatId(0))).header("Authorization", intruder.bearer()))
                .andExpect(status().isConflict());

        String key = "seat:" + event.id() + ":" + event.seatId(0);
        assertThat(redis.opsForValue().get(key)).isEqualTo(String.valueOf(owner.id()));
    }

    @Test
    void releasingASeatNobodyHoldsIsANoOp() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();

        mockMvc.perform(delete(holdUrl(event.id(), event.seatId(0))).header("Authorization", user.bearer()))
                .andExpect(status().isNoContent());
    }

    @Test
    void seatMapShowsHeldAndBookedOverAvailable() throws Exception {
        TestEvent event = fixtures.newEvent(3);
        TestUser user = fixtures.newUser();
        mockMvc.perform(post(holdUrl(event.id(), event.seatId(0))).header("Authorization", user.bearer()))
                .andExpect(status().isOk());
        Seat booked = seatRepository.findById(event.seatId(1)).orElseThrow();
        booked.markBooked();
        seatRepository.save(booked);

        mockMvc.perform(get("/api/events/{id}/seats", event.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("HELD"))
                .andExpect(jsonPath("$[1].status").value("BOOKED"))
                .andExpect(jsonPath("$[2].status").value("AVAILABLE"));
    }

    @Test
    void holdExpiresByItselfAndTheSeatBecomesAvailableAgain() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser first = fixtures.newUser();
        TestUser second = fixtures.newUser();
        mockMvc.perform(post(holdUrl(event.id(), event.seatId(0))).header("Authorization", first.bearer()))
                .andExpect(status().isOk());
        String key = "seat:" + event.id() + ":" + event.seatId(0);

        // Shorten the real Redis TTL to one second instead of waiting ten minutes.
        redis.expire(key, Duration.ofSeconds(1));
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> redis.opsForValue().get(key) == null);

        mockMvc.perform(get("/api/events/{id}/seats", event.id()))
                .andExpect(jsonPath("$[0].status").value("AVAILABLE"));
        mockMvc.perform(post(holdUrl(event.id(), event.seatId(0))).header("Authorization", second.bearer()))
                .andExpect(status().isOk());
    }
}
