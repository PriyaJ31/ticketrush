package com.ticketrush.waitingroom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketrush.Concurrently;
import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestEvent;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import java.time.Duration;
import java.util.List;
import java.util.stream.LongStream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The ticker is off, so each test decides exactly when an admission round happens. */
@SpringBootTest(properties = {
        "app.waiting-room.enabled=true",
        "app.waiting-room.scheduling-enabled=false",
        "app.waiting-room.admit-batch=3",
        "app.waiting-room.admit-interval=500ms",
        "app.waiting-room.admission-ttl=2s"})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestFixtures.class})
class WaitingRoomIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TestFixtures fixtures;
    @Autowired
    private WaitingRoomService waitingRoom;
    @Autowired
    private WaitingRoomRepository repository;
    @Autowired
    private StringRedisTemplate redis;

    private ResultActions hold(TestUser user, TestEvent event) throws Exception {
        return mockMvc.perform(post("/api/events/" + event.id() + "/seats/" + event.seatId(0) + "/hold")
                .header("Authorization", user.bearer()));
    }

    private QueueStatus statusOf(TestUser user, TestEvent event) {
        return waitingRoom.status(user.id(), event.id()).status();
    }

    /** Runs admission rounds until one is allowed through by the rate gate. */
    private void admitNextBatch(TestEvent event) {
        Awaitility.await().atMost(Duration.ofSeconds(3)).pollInterval(Duration.ofMillis(50))
                .until(() -> waitingRoom.admit(event.id()) > 0);
    }

    @Test
    void holdingASeatWithoutAPassIsForbiddenAndLeavesNoHold() throws Exception {
        TestEvent event = fixtures.newEvent(1);

        hold(fixtures.newUser(), event)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("waiting room")));

        assertThat(redis.hasKey("seat:" + event.id() + ":" + event.seatId(0))).isFalse();
    }

    @Test
    void joiningOverHttpGivesAPlaceAndJoiningAgainKeepsIt() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser first = fixtures.newUser();
        TestUser second = fixtures.newUser();
        String url = "/api/events/" + event.id() + "/waiting-room";

        mockMvc.perform(get(url).header("Authorization", first.bearer()))
                .andExpect(jsonPath("$.status").value("NOT_JOINED"));
        mockMvc.perform(post(url).header("Authorization", first.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.position").value(1))
                .andExpect(jsonPath("$.estimatedWaitSeconds").value(1));
        mockMvc.perform(post(url).header("Authorization", second.bearer()))
                .andExpect(jsonPath("$.position").value(2));
        mockMvc.perform(post(url).header("Authorization", first.bearer()))
                .andExpect(jsonPath("$.position").value(1));
    }

    @Test
    void usersAreAdmittedInArrivalOrderOneBatchPerInterval() {
        TestEvent event = fixtures.newEvent(1);
        List<TestUser> users = fixtures.newUsers(7);
        users.forEach(u -> waitingRoom.join(u.id(), event.id()));

        assertThat(waitingRoom.admit(event.id())).isEqualTo(3);
        // The interval is used up, however often admission is asked for.
        assertThat(waitingRoom.admit(event.id())).isZero();
        assertThat(users.subList(0, 3)).allSatisfy(u -> assertThat(statusOf(u, event)).isEqualTo(QueueStatus.ADMITTED));
        assertThat(users.subList(3, 7)).allSatisfy(u -> assertThat(statusOf(u, event)).isEqualTo(QueueStatus.WAITING));
        assertThat(waitingRoom.status(users.get(3).id(), event.id()).position()).isEqualTo(1);

        admitNextBatch(event);
        assertThat(users.subList(3, 6)).allSatisfy(u -> assertThat(statusOf(u, event)).isEqualTo(QueueStatus.ADMITTED));
        assertThat(statusOf(users.get(6), event)).isEqualTo(QueueStatus.WAITING);

        admitNextBatch(event);
        assertThat(statusOf(users.get(6), event)).isEqualTo(QueueStatus.ADMITTED);
        assertThat(repository.eventsWithQueues()).doesNotContain(event.id());
    }

    @Test
    void manyInstancesAskingAtOnceStillAdmitOnlyOneBatch() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        fixtures.newUsers(20).forEach(u -> waitingRoom.join(u.id(), event.id()));

        List<Long> admitted = Concurrently.run(30, i -> () -> waitingRoom.admit(event.id()));

        assertThat(admitted.stream().mapToLong(Long::longValue).sum()).isEqualTo(3);
    }

    @Test
    void simultaneousJoinsGetDistinctPlaces() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        List<TestUser> users = fixtures.newUsers(100);

        List<Long> positions = Concurrently.run(100,
                i -> () -> waitingRoom.join(users.get(i).id(), event.id()).position());

        assertThat(positions).containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1, 100).boxed().toList());
    }

    @Test
    void anAdmittedUserCanHoldUntilThePassExpiresAndThenQueuesAgain() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        waitingRoom.join(user.id(), event.id());
        waitingRoom.admit(event.id());
        assertThat(waitingRoom.status(user.id(), event.id()).admissionExpiresAt()).isNotNull();

        hold(user, event).andExpect(status().isOk());

        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> statusOf(user, event) == QueueStatus.NOT_JOINED);
        hold(user, event).andExpect(status().isForbidden());
        assertThat(waitingRoom.join(user.id(), event.id()).status()).isEqualTo(QueueStatus.WAITING);
    }

    @Test
    void aPassIsValidForItsOwnEventOnly() throws Exception {
        TestEvent admittedTo = fixtures.newEvent(1);
        TestEvent other = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        waitingRoom.join(user.id(), admittedTo.id());
        waitingRoom.admit(admittedTo.id());

        hold(user, other).andExpect(status().isForbidden());
    }

    @Test
    void theWaitingRoomNeedsALogin() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        String url = "/api/events/" + event.id() + "/waiting-room";

        // GET /api/events/** is public in general, so this checks the exception to that rule.
        mockMvc.perform(get(url)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(url)).andExpect(status().isUnauthorized());
    }

    @Test
    void joiningAnUnknownEventIsNotFoundAndCreatesNoQueue() throws Exception {
        mockMvc.perform(post("/api/events/999999/waiting-room").header("Authorization", fixtures.newUser().bearer()))
                .andExpect(status().isNotFound());

        assertThat(repository.eventsWithQueues()).doesNotContain(999999L);
    }
}
