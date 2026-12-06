package com.ticketrush.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketrush.Concurrently;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pure unit test of the mock provider: no Spring, no Docker. */
class MockPaymentGatewayTest {

    private static MockPaymentGateway gatewayWithDefault(PaymentProperties.Outcome outcome) {
        return new MockPaymentGateway(new PaymentProperties(Duration.ofMillis(20),
                new PaymentProperties.Mock(Duration.ZERO, outcome)));
    }

    private static ChargeRequest request(String key, String method) {
        return new ChargeRequest(key, 5_000, method);
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    @Test
    void successTokenChargesAndReturnsAReference() {
        MockPaymentGateway gateway = gatewayWithDefault(PaymentProperties.Outcome.SUCCESS);

        ChargeResult result = gateway.charge(request(newKey(), "tok_success"));

        assertThat(result.status()).isEqualTo(ChargeResult.Status.SUCCEEDED);
        assertThat(result.providerReference()).isNotBlank();
        assertThat(gateway.realChargeCount()).isEqualTo(1);
    }

    @Test
    void declineTokenDeclinesWithoutCharging() {
        MockPaymentGateway gateway = gatewayWithDefault(PaymentProperties.Outcome.SUCCESS);

        ChargeResult result = gateway.charge(request(newKey(), "tok_decline"));

        assertThat(result.status()).isEqualTo(ChargeResult.Status.DECLINED);
        assertThat(result.declineReason()).isEqualTo("card_declined");
        assertThat(gateway.realChargeCount()).isZero();
    }

    @Test
    void configuredDefaultAppliesWhenNoTokenIsSent() {
        MockPaymentGateway declining = gatewayWithDefault(PaymentProperties.Outcome.DECLINE);
        MockPaymentGateway timingOut = gatewayWithDefault(PaymentProperties.Outcome.TIMEOUT);

        assertThat(declining.charge(request(newKey(), null)).status()).isEqualTo(ChargeResult.Status.DECLINED);
        assertThatThrownBy(() -> timingOut.charge(request(newKey(), null)))
                .isInstanceOf(PaymentGatewayTimeoutException.class);
    }

    @Test
    void unknownTokenIsDeclined() {
        ChargeResult result = gatewayWithDefault(PaymentProperties.Outcome.SUCCESS)
                .charge(request(newKey(), "tok_made_up"));

        assertThat(result.status()).isEqualTo(ChargeResult.Status.DECLINED);
        assertThat(result.declineReason()).isEqualTo("unknown_payment_method");
    }

    @Test
    void sameKeyIsChargedOnlyOnce() {
        MockPaymentGateway gateway = gatewayWithDefault(PaymentProperties.Outcome.SUCCESS);
        String key = newKey();

        ChargeResult first = gateway.charge(request(key, "tok_success"));
        for (int i = 0; i < 4; i++) {
            assertThat(gateway.charge(request(key, "tok_success"))).isEqualTo(first);
        }

        assertThat(gateway.realChargeCount()).isEqualTo(1);
    }

    @Test
    void fiftyParallelCallsWithOneKeyChargeOnce() throws Exception {
        MockPaymentGateway gateway = gatewayWithDefault(PaymentProperties.Outcome.SUCCESS);
        String key = newKey();

        List<ChargeResult> results = Concurrently.run(50, i -> () -> gateway.charge(request(key, "tok_success")));

        assertThat(results).doesNotContainNull().allMatch(r -> r.equals(results.get(0)));
        assertThat(gateway.realChargeCount()).isEqualTo(1);
    }

    @Test
    void timeoutTokenLosesTheResponseOnceButRetryReturnsTheOriginalSuccess() {
        MockPaymentGateway gateway = gatewayWithDefault(PaymentProperties.Outcome.SUCCESS);
        String key = newKey();

        // The charge DID go through, yet the caller sees a timeout: the outcome is unknown to them.
        assertThatThrownBy(() -> gateway.charge(request(key, "tok_timeout")))
                .isInstanceOf(PaymentGatewayTimeoutException.class);
        assertThat(gateway.realChargeCount()).isEqualTo(1);

        // Retrying with the same key returns the original result and does not charge again.
        ChargeResult retry = gateway.charge(request(key, "tok_timeout"));
        assertThat(retry.status()).isEqualTo(ChargeResult.Status.SUCCEEDED);
        assertThat(gateway.realChargeCount()).isEqualTo(1);
    }

    @Test
    void refundingTwiceIsHarmless() {
        MockPaymentGateway gateway = gatewayWithDefault(PaymentProperties.Outcome.SUCCESS);
        String reference = gateway.charge(request(newKey(), "tok_success")).providerReference();

        assertThatCode(() -> {
            gateway.refund(reference);
            gateway.refund(reference);
        }).doesNotThrowAnyException();
    }
}
