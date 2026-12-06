package com.ticketrush.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestEvent;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import java.time.Duration;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** Whole pipeline with the real background ticker running: a purchase over HTTP ends in a notification. */
@SpringBootTest(properties = "app.messaging.scheduling-enabled=true")
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestFixtures.class, RecordingNotificationSender.Config.class})
class MessagingEndToEndTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TestFixtures fixtures;
    @Autowired
    private RecordingNotificationSender sender;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aPurchaseOverHttpEventuallyProducesANotificationWithoutAnyManualStep() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        mockMvc.perform(post("/api/events/" + event.id() + "/seats/" + event.seatId(0) + "/hold")
                .header("Authorization", user.bearer())).andExpect(status().isOk());

        String body = mockMvc.perform(post("/api/bookings").header("Authorization", user.bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":" + event.id() + ",\"seatIds\":[" + event.seatId(0) + "]}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Number bookingId = JsonPath.read(body, "$.id");

        Awaitility.await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(sender.sent).extracting(Notification::subject)
                        .contains("Booking #" + bookingId + " confirmed"));
        assertThat(jdbc.queryForObject(
                "SELECT published_at IS NOT NULL FROM outbox WHERE aggregate_type = 'BOOKING' AND aggregate_id = ?",
                Boolean.class, bookingId.longValue())).isTrue();
    }
}
