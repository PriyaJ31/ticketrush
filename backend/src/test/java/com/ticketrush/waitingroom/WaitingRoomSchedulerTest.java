package com.ticketrush.waitingroom;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestEvent;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import java.time.Duration;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/** With the real ticker running: join, wait, hold, without anyone triggering admission by hand. */
@SpringBootTest(properties = {
        "app.waiting-room.enabled=true",
        "app.waiting-room.scheduling-enabled=true",
        "app.waiting-room.admit-batch=1",
        "app.waiting-room.admit-interval=300ms",
        "app.waiting-room.poll-interval=50ms"})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestFixtures.class})
class WaitingRoomSchedulerTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TestFixtures fixtures;
    @Autowired
    private WaitingRoomService waitingRoom;

    @Test
    void queuedUsersAreAdmittedAutomaticallyAndCanThenHold() throws Exception {
        TestEvent event = fixtures.newEvent(2);
        TestUser first = fixtures.newUser();
        TestUser second = fixtures.newUser();
        waitingRoom.join(first.id(), event.id());
        waitingRoom.join(second.id(), event.id());

        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> waitingRoom.status(second.id(), event.id()).status() == QueueStatus.ADMITTED);

        mockMvc.perform(post("/api/events/" + event.id() + "/seats/" + event.seatId(1) + "/hold")
                .header("Authorization", second.bearer())).andExpect(status().isOk());
    }
}
