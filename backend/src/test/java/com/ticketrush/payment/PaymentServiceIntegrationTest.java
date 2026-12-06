package com.ticketrush.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketrush.Concurrently;
import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** PaymentService against a real database and the real mock provider. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, TestFixtures.class})
class PaymentServiceIntegrationTest {

    @Autowired
    private PaymentService paymentService;
    @Autowired
    private MockPaymentGateway gateway;
    @Autowired
    private TestFixtures fixtures;
    @Autowired
    private JdbcTemplate jdbc;

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private String statusInDb(Long paymentId) {
        return jdbc.queryForObject("SELECT status FROM payments WHERE id = ?", String.class, paymentId);
    }

    private int paymentsFor(TestUser user, String key) {
        return jdbc.queryForObject("SELECT count(*) FROM payments WHERE user_id = ? AND idempotency_key = ?",
                Integer.class, user.id(), key);
    }

    @Test
    void successfulChargeIsSavedAsSucceeded() {
        TestUser user = fixtures.newUser();

        PaymentSummary payment = paymentService.charge(user.id(), newKey(), 12_345, "tok_success");

        assertThat(payment.status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(payment.amountCents()).isEqualTo(12_345);
        assertThat(statusInDb(payment.id())).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT provider_reference FROM payments WHERE id = ?",
                String.class, payment.id())).isNotBlank();
    }

    @Test
    void declinedChargeIsSavedWithItsReason() {
        TestUser user = fixtures.newUser();

        PaymentSummary payment = paymentService.charge(user.id(), newKey(), 5_000, "tok_decline");

        assertThat(payment.status()).isEqualTo(PaymentStatus.DECLINED);
        assertThat(payment.failureReason()).isEqualTo("card_declined");
        assertThat(statusInDb(payment.id())).isEqualTo("DECLINED");
    }

    @Test
    void chargingTheSameKeyTwiceReturnsTheSamePaymentAndChargesOnce() {
        TestUser user = fixtures.newUser();
        String key = newKey();
        int before = gateway.realChargeCount();

        PaymentSummary first = paymentService.charge(user.id(), key, 5_000, "tok_success");
        PaymentSummary second = paymentService.charge(user.id(), key, 5_000, "tok_success");

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(paymentsFor(user, key)).isEqualTo(1);
        assertThat(gateway.realChargeCount() - before).isEqualTo(1);
    }

    @Test
    void timeoutIsSavedAsTimedOutAndRetryWithTheSameKeyResolvesWithoutChargingTwice() {
        TestUser user = fixtures.newUser();
        String key = newKey();
        int before = gateway.realChargeCount();

        assertThatThrownBy(() -> paymentService.charge(user.id(), key, 5_000, "tok_timeout"))
                .isInstanceOf(PaymentTimeoutException.class);
        Long paymentId = paymentService.find(user.id(), key).orElseThrow().id();
        assertThat(statusInDb(paymentId)).isEqualTo("TIMED_OUT");

        PaymentSummary retry = paymentService.charge(user.id(), key, 5_000, "tok_timeout");

        assertThat(retry.id()).isEqualTo(paymentId);
        assertThat(retry.status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(gateway.realChargeCount() - before).as("provider charged exactly once").isEqualTo(1);
    }

    @Test
    void theAmountSavedOnFirstContactIsKeptOnRetry() {
        TestUser user = fixtures.newUser();
        String key = newKey();
        assertThatThrownBy(() -> paymentService.charge(user.id(), key, 5_000, "tok_timeout"))
                .isInstanceOf(PaymentTimeoutException.class);

        PaymentSummary retry = paymentService.charge(user.id(), key, 999_999, "tok_timeout");

        assertThat(retry.amountCents()).isEqualTo(5_000);
    }

    @Test
    void twentyParallelChargesWithOneKeyMakeOnePaymentAndOneRealCharge() throws Exception {
        TestUser user = fixtures.newUser();
        String key = newKey();
        int before = gateway.realChargeCount();

        List<PaymentSummary> results = Concurrently.run(20,
                i -> () -> paymentService.charge(user.id(), key, 5_000, "tok_success"));

        assertThat(results).allMatch(p -> p.status() == PaymentStatus.SUCCEEDED);
        assertThat(results.stream().map(PaymentSummary::id).distinct()).hasSize(1);
        assertThat(paymentsFor(user, key)).isEqualTo(1);
        assertThat(gateway.realChargeCount() - before).isEqualTo(1);
    }

    @Test
    void refundMarksThePaymentRefundedAndIsRepeatable() {
        TestUser user = fixtures.newUser();
        PaymentSummary payment = paymentService.charge(user.id(), newKey(), 5_000, "tok_success");

        assertThat(paymentService.refund(payment.id())).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(paymentService.refund(payment.id())).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(statusInDb(payment.id())).isEqualTo("REFUNDED");
    }

    @Test
    void aDeclinedPaymentCannotBeRefunded() {
        TestUser user = fixtures.newUser();
        PaymentSummary payment = paymentService.charge(user.id(), newKey(), 5_000, "tok_decline");

        assertThatThrownBy(() -> paymentService.refund(payment.id())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void databaseRejectsASecondPaymentForTheSameUserAndKey() {
        TestUser user = fixtures.newUser();
        String key = newKey();
        paymentService.charge(user.id(), key, 5_000, "tok_success");

        // Bypass all application logic: the unique constraint alone must stop a duplicate.
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO payments (user_id, idempotency_key, amount_cents, status) VALUES (?, ?, 5000, 'PENDING')",
                user.id(), key))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void theSameKeyFromTwoUsersMakesTwoIndependentPayments() {
        TestUser alice = fixtures.newUser();
        TestUser bob = fixtures.newUser();
        String key = newKey();

        PaymentSummary a = paymentService.charge(alice.id(), key, 5_000, "tok_success");
        PaymentSummary b = paymentService.charge(bob.id(), key, 5_000, "tok_success");

        assertThat(a.id()).isNotEqualTo(b.id());
    }
}
