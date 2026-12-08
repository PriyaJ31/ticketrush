package com.ticketrush.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestEvent;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Metrics export is off in tests by default, so it is switched on here. */
@SpringBootTest(properties = {
        "spring.test.metrics.export=true",
        "management.prometheus.metrics.export.enabled=true"})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestFixtures.class})
class MetricsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TestFixtures fixtures;
    @Autowired
    private MeterRegistry registry;

    private double count(String name, String result) {
        return registry.get(name).tag("result", result).counter().count();
    }

    @Test
    void aPurchaseAndARefusedHoldAreCounted() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser buyer = fixtures.newUser();
        String hold = "/api/events/" + event.id() + "/seats/" + event.seatId(0) + "/hold";
        double acquired = count("ticketrush.holds", "acquired");
        double denied = count("ticketrush.holds", "denied");
        double confirmed = count("ticketrush.bookings", "confirmed");
        double replayed = count("ticketrush.bookings", "replayed");
        double paid = count("ticketrush.payments", "succeeded");

        mockMvc.perform(post(hold).header("Authorization", buyer.bearer())).andExpect(status().isOk());
        mockMvc.perform(post(hold).header("Authorization", fixtures.newUser().bearer()))
                .andExpect(status().isConflict());
        String key = UUID.randomUUID().toString();
        for (int attempt = 0; attempt < 2; attempt++) {
            mockMvc.perform(post("/api/bookings").header("Authorization", buyer.bearer())
                            .header("Idempotency-Key", key)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"eventId\":" + event.id() + ",\"seatIds\":[" + event.seatId(0) + "]}"))
                    .andExpect(status().isCreated());
        }

        assertThat(count("ticketrush.holds", "acquired")).isEqualTo(acquired + 1);
        assertThat(count("ticketrush.holds", "denied")).isEqualTo(denied + 1);
        assertThat(count("ticketrush.bookings", "confirmed")).isEqualTo(confirmed + 1);
        assertThat(count("ticketrush.bookings", "replayed")).isEqualTo(replayed + 1);
        assertThat(count("ticketrush.payments", "succeeded")).isEqualTo(paid + 1);
    }

    @Test
    void prometheusCanScrapeWithoutALogin() throws Exception {
        mockMvc.perform(get("/api/events")).andExpect(status().isOk());

        String body = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).contains(
                "ticketrush_holds_total{", "ticketrush_bookings_total{", "ticketrush_payments_total{",
                "ticketrush_notifications_total{", "ticketrush_ratelimit_rejected_total",
                "ticketrush_waitingroom_admitted_total", "ticketrush_waitingroom_queued",
                "ticketrush_outbox_pending", "http_server_requests_seconds_bucket", "hikaricp_connections_active");
    }

    @Test
    void otherActuatorEndpointsStayClosed() throws Exception {
        mockMvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
    }
}
