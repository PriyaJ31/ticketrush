package com.ticketrush.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestEvent;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import com.ticketrush.payment.ChargeRequest;
import com.ticketrush.payment.ChargeResult;
import com.ticketrush.payment.MockPaymentGateway;
import com.ticketrush.payment.PaymentGateway;
import com.ticketrush.payment.PaymentGatewayException;
import com.ticketrush.payment.PaymentProperties;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The scariest race: a user pays, and while the provider is working their 10-minute hold expires and someone
 * else books the seat. A scripted gateway lets the test run that exact sequence on purpose, every time.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestFixtures.class, PaymentRaceIntegrationTest.ScriptedGatewayConfig.class})
class PaymentRaceIntegrationTest {

    /** Wraps the real mock provider; can run a one-shot action in the middle of a charge and break refunds. */
    static class ScriptedGateway implements PaymentGateway {

        private final PaymentGateway delegate;
        private volatile Runnable duringNextCharge = () -> { };
        volatile boolean failRefunds;

        ScriptedGateway(PaymentGateway delegate) {
            this.delegate = delegate;
        }

        void duringNextCharge(Runnable action) {
            this.duringNextCharge = action;
        }

        @Override
        public ChargeResult charge(ChargeRequest request) {
            Runnable action = duringNextCharge;
            duringNextCharge = () -> { }; // one-shot, so the script's own bookings do not trigger it again
            action.run();
            return delegate.charge(request);
        }

        @Override
        public void refund(String providerReference) {
            if (failRefunds) {
                throw new PaymentGatewayException("provider is down");
            }
            delegate.refund(providerReference);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ScriptedGatewayConfig {
        @Bean
        @Primary
        ScriptedGateway scriptedGateway(PaymentProperties properties) {
            return new ScriptedGateway(new MockPaymentGateway(properties));
        }
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TestFixtures fixtures;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ScriptedGateway gateway;

    @AfterEach
    void reset() {
        gateway.failRefunds = false;
        gateway.duringNextCharge(() -> { });
    }

    private void hold(TestUser user, TestEvent event) throws Exception {
        mockMvc.perform(post("/api/events/" + event.id() + "/seats/" + event.seatId(0) + "/hold")
                .header("Authorization", user.bearer())).andExpect(status().isOk());
    }

    private ResultActions book(TestUser user, String key, TestEvent event) throws Exception {
        return mockMvc.perform(post("/api/bookings").header("Authorization", user.bearer())
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":" + event.id() + ",\"seatIds\":[" + event.seatId(0) + "]}"));
    }

    /** While A's payment is in flight: A's hold expires, then B holds and books the same seat. */
    private void stealSeatDuringPayment(TestEvent event, TestUser thief) {
        gateway.duringNextCharge(() -> {
            try {
                redis.delete("seat:" + event.id() + ":" + event.seatId(0));
                hold(thief, event);
                book(thief, UUID.randomUUID().toString(), event).andExpect(status().isCreated());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private String paymentStatusOf(TestUser user) {
        return jdbc.queryForObject("SELECT status FROM payments WHERE user_id = ?", String.class, user.id());
    }

    @Test
    void paidButSeatLostMeansAutomaticRefundAndAReplayableAnswer() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser victim = fixtures.newUser();
        TestUser thief = fixtures.newUser();
        hold(victim, event);
        stealSeatDuringPayment(event, thief);
        String key = UUID.randomUUID().toString();

        book(victim, key, event)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("refunded")));

        assertThat(paymentStatusOf(victim)).isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bookings WHERE user_id = ?", Integer.class,
                victim.id())).isZero();
        assertThat(jdbc.queryForObject("SELECT user_id FROM bookings WHERE event_id = ?", Long.class,
                event.id())).as("the seat belongs to the thief").isEqualTo(thief.id());
        book(victim, key, event)
                .andExpect(status().isConflict())
                .andExpect(header().string("Idempotent-Replayed", "true"));
        assertThat(paymentStatusOf(victim)).as("replay does not touch the payment").isEqualTo("REFUNDED");
    }

    @Test
    void ifTheRefundAlsoFailsThePaymentIsMarkedForManualFollowUp() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser victim = fixtures.newUser();
        TestUser thief = fixtures.newUser();
        hold(victim, event);
        stealSeatDuringPayment(event, thief);
        gateway.failRefunds = true;

        book(victim, UUID.randomUUID().toString(), event)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("could not refund")));

        assertThat(paymentStatusOf(victim)).isEqualTo("REFUND_FAILED");
    }
}
