package com.ticketrush.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ticketrush.Concurrently;
import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestEvent;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import com.ticketrush.payment.MockPaymentGateway;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** Paying for a booking over HTTP: idempotency, declines, provider timeouts and safe retries. */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestFixtures.class})
class BookingPaymentIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TestFixtures fixtures;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MockPaymentGateway gateway;

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private void hold(TestUser user, TestEvent event, int seatIndex) throws Exception {
        mockMvc.perform(post("/api/events/" + event.id() + "/seats/" + event.seatId(seatIndex) + "/hold")
                .header("Authorization", user.bearer())).andExpect(status().isOk());
    }

    private ResultActions book(TestUser user, String key, TestEvent event, String paymentMethod, int... seatIndexes)
            throws Exception {
        String ids = java.util.Arrays.stream(seatIndexes).mapToObj(i -> String.valueOf(event.seatId(i)))
                .collect(Collectors.joining(","));
        String method = paymentMethod == null ? "" : ",\"paymentMethod\":\"" + paymentMethod + "\"";
        return mockMvc.perform(post("/api/bookings").header("Authorization", user.bearer())
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":" + event.id() + ",\"seatIds\":[" + ids + "]" + method + "}"));
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private String holdKey(TestEvent event, int seatIndex) {
        return "seat:" + event.id() + ":" + event.seatId(seatIndex);
    }

    @Test
    void paidBookingIsPricedByTheServerAndLinkedToItsPayment() throws Exception {
        TestEvent event = fixtures.newEvent(2);
        TestUser user = fixtures.newUser();
        hold(user, event, 0);
        hold(user, event, 1);

        String body = book(user, newKey(), event, "tok_success", 0, 1)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalCents").value(10_000))
                .andReturn().getResponse().getContentAsString();

        Number bookingId = JsonPath.read(body, "$.id");
        Number paymentId = JsonPath.read(body, "$.paymentId");
        assertThat(jdbc.queryForObject("SELECT payment_id FROM bookings WHERE id = ?", Long.class,
                bookingId.longValue())).isEqualTo(paymentId.longValue());
        assertThat(jdbc.queryForObject("SELECT amount_cents || ':' || status FROM payments WHERE id = ?",
                String.class, paymentId.longValue())).isEqualTo("10000:SUCCEEDED");
    }

    @Test
    void retryingWithTheSameKeyReplaysTheSameBookingAndChargesOnce() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        hold(user, event, 0);
        String key = newKey();
        int chargesBefore = gateway.realChargeCount();

        String first = book(user, key, event, "tok_success", 0)
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andReturn().getResponse().getContentAsString();
        String second = book(user, key, event, "tok_success", 0)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat((Number) JsonPath.read(second, "$.id")).isEqualTo(JsonPath.read(first, "$.id"));
        assertThat(count("SELECT count(*) FROM bookings WHERE event_id = ?", event.id())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM payments WHERE user_id = ?", user.id())).isEqualTo(1);
        assertThat(gateway.realChargeCount() - chargesBefore).isEqualTo(1);
    }

    @Test
    void theSameKeyWithADifferentRequestIsRejectedWith422() throws Exception {
        TestEvent event = fixtures.newEvent(2);
        TestUser user = fixtures.newUser();
        hold(user, event, 0);
        hold(user, event, 1);
        String key = newKey();
        book(user, key, event, "tok_success", 0).andExpect(status().isCreated());

        book(user, key, event, "tok_success", 1)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.message").value(containsString("different request")));
    }

    @Test
    void missingOrMalformedKeysAreRejectedWith400() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        hold(user, event, 0);

        mockMvc.perform(post("/api/bookings").header("Authorization", user.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":" + event.id() + ",\"seatIds\":[" + event.seatId(0) + "]}"))
                .andExpect(status().isBadRequest());
        book(user, "short", event, null, 0).andExpect(status().isBadRequest());
        assertThat(count("SELECT count(*) FROM payments WHERE user_id = ?", user.id())).isZero();
    }

    @Test
    void declinedCardReturns402KeepsTheHoldAndAllowsANewAttempt() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        hold(user, event, 0);
        String declinedKey = newKey();

        book(user, declinedKey, event, "tok_decline", 0)
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.message").value("Payment declined: card_declined"));

        assertThat(redis.hasKey(holdKey(event, 0))).as("hold survives a decline").isTrue();
        assertThat(count("SELECT count(*) FROM bookings WHERE event_id = ?", event.id())).isZero();
        // The same key replays the same final answer instead of trying the card again.
        book(user, declinedKey, event, "tok_decline", 0)
                .andExpect(status().isPaymentRequired())
                .andExpect(header().string("Idempotent-Replayed", "true"));
        // A new purchase attempt (new key, working card) succeeds.
        book(user, newKey(), event, "tok_success", 0).andExpect(status().isCreated());
    }

    @Test
    void unknownPaymentTokenIsDeclined() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        hold(user, event, 0);

        book(user, newKey(), event, "tok_made_up", 0)
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.message").value(containsString("unknown_payment_method")));
    }

    @Test
    void providerTimeoutReturns504ThenRetryWithTheSameKeyBooksWithoutChargingTwice() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        hold(user, event, 0);
        String key = newKey();
        int chargesBefore = gateway.realChargeCount();

        book(user, key, event, "tok_timeout", 0)
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.message").value(containsString("Retry with the same Idempotency-Key")));

        assertThat(count("SELECT count(*) FROM bookings WHERE event_id = ?", event.id())).as("no booking yet").isZero();
        assertThat(redis.hasKey(holdKey(event, 0))).as("seat still held").isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE user_id = ?", String.class, user.id()))
                .isEqualTo("TIMED_OUT");

        book(user, key, event, "tok_timeout", 0).andExpect(status().isCreated());

        assertThat(count("SELECT count(*) FROM payments WHERE user_id = ?", user.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE user_id = ?", String.class, user.id()))
                .isEqualTo("SUCCEEDED");
        assertThat(count("SELECT count(*) FROM bookings WHERE event_id = ?", event.id())).isEqualTo(1);
        assertThat(gateway.realChargeCount() - chargesBefore).as("provider charged once").isEqualTo(1);
    }

    @Test
    void ifTheHoldExpiresAfterATimeoutTheRetryStillCompletesBecauseMoneyMoved() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        hold(user, event, 0);
        String key = newKey();
        book(user, key, event, "tok_timeout", 0).andExpect(status().isGatewayTimeout());

        redis.delete(holdKey(event, 0)); // the 10 minutes ran out while the user was retrying

        book(user, key, event, "tok_timeout", 0).andExpect(status().isCreated());
        assertThat(count("SELECT count(*) FROM bookings WHERE event_id = ?", event.id())).isEqualTo(1);
    }

    @Test
    void ifSomeoneElseTakesTheSeatAfterATimeoutTheRetryIsRefundedAndReplayable() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser slow = fixtures.newUser();
        TestUser quick = fixtures.newUser();
        hold(slow, event, 0);
        String key = newKey();
        book(slow, key, event, "tok_timeout", 0).andExpect(status().isGatewayTimeout());

        redis.delete(holdKey(event, 0));
        hold(quick, event, 0);
        book(quick, newKey(), event, "tok_success", 0).andExpect(status().isCreated());

        book(slow, key, event, "tok_timeout", 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("refunded")));
        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE user_id = ?", String.class, slow.id()))
                .isEqualTo("REFUNDED");
        assertThat(count("SELECT count(*) FROM bookings WHERE user_id = ?", slow.id())).isZero();
        assertThat(count("SELECT count(*) FROM booking_seats WHERE seat_id = ?", event.seatId(0))).isEqualTo(1);

        book(slow, key, event, "tok_timeout", 0)
                .andExpect(status().isConflict())
                .andExpect(header().string("Idempotent-Replayed", "true"));
    }

    @Test
    void ifTheIdempotencyRecordIsLostTheRetryStillReturnsTheSameBookingAndDoesNotRefundIt() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        hold(user, event, 0);
        String key = newKey();
        String first = book(user, key, event, "tok_success", 0).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        jdbc.update("DELETE FROM idempotency_records WHERE user_id = ?", user.id()); // simulate losing the record

        String second = book(user, key, event, "tok_success", 0)
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andReturn().getResponse().getContentAsString();

        assertThat((Number) JsonPath.read(second, "$.id")).isEqualTo(JsonPath.read(first, "$.id"));
        assertThat(count("SELECT count(*) FROM bookings WHERE event_id = ?", event.id())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM payments WHERE user_id = ?", user.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE user_id = ?", String.class, user.id()))
                .as("a payment that funds a booking is never refunded").isEqualTo("SUCCEEDED");
    }

    @Test
    void twentyParallelRetriesOfOneRequestMakeOneBookingAndOneCharge() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        hold(user, event, 0);
        String key = newKey();
        int chargesBefore = gateway.realChargeCount();

        List<MvcResult> results = Concurrently.run(20, i -> () -> book(user, key, event, "tok_success", 0).andReturn());

        List<Integer> statuses = results.stream().map(r -> r.getResponse().getStatus()).toList();
        assertThat(statuses).allMatch(s -> s == 201 || s == 409);
        assertThat(statuses).contains(201);
        List<Number> ids = results.stream().filter(r -> r.getResponse().getStatus() == 201).map(r -> {
            try {
                return (Number) JsonPath.read(r.getResponse().getContentAsString(), "$.id");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).distinct().toList();
        assertThat(ids).as("every success is the same booking").hasSize(1);
        assertThat(count("SELECT count(*) FROM bookings WHERE event_id = ?", event.id())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM payments WHERE user_id = ?", user.id())).isEqualTo(1);
        assertThat(gateway.realChargeCount() - chargesBefore).isEqualTo(1);
    }
}
