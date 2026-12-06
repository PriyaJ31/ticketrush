package com.ticketrush.payment;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * A fake payment provider that behaves like a real one where it matters:
 * <ul>
 *   <li>idempotent per key: a repeated charge returns the original result and never charges again;</li>
 *   <li>the outcome is chosen by a test token in the request (like Stripe's test cards), or by the configured
 *       default when no token is sent: {@code tok_success}, {@code tok_decline}, {@code tok_timeout};</li>
 *   <li>{@code tok_timeout} means "the charge went through but the response was lost": the first call times
 *       out although money moved, and a retry with the same key returns the original success.</li>
 * </ul>
 * State is in memory, so it resets when the app restarts. That is fine for a mock.
 */
@Component
public class MockPaymentGateway implements PaymentGateway {

    private static final Logger log = LoggerFactory.getLogger(MockPaymentGateway.class);

    private record Charge(ChargeResult result, AtomicBoolean dropNextResponse) {
    }

    private final PaymentProperties properties;
    private final Map<String, Charge> charges = new ConcurrentHashMap<>();
    private final Set<String> refunded = ConcurrentHashMap.newKeySet();
    private final AtomicInteger realCharges = new AtomicInteger();

    public MockPaymentGateway(PaymentProperties properties) {
        this.properties = properties;
    }

    @Override
    public ChargeResult charge(ChargeRequest request) {
        // computeIfAbsent runs the mapping function once per key even when threads race, so a key is
        // never charged twice. It does no sleeping inside, to avoid blocking other keys.
        Charge charge = charges.computeIfAbsent(request.idempotencyKey(), key -> decide(request));
        pause(properties.mock().latency().toMillis());
        if (charge.dropNextResponse().compareAndSet(true, false)) {
            pause(properties.timeout().toMillis());
            log.info("Mock provider: response lost for key={}", request.idempotencyKey());
            throw new PaymentGatewayTimeoutException("Payment provider did not respond");
        }
        return charge.result();
    }

    @Override
    public void refund(String providerReference) {
        if (refunded.add(providerReference)) { // idempotent: refunding twice is a no-op
            log.info("Mock provider: refunded {}", providerReference);
        }
    }

    /** How many distinct charges the provider has really processed (for tests). */
    public int realChargeCount() {
        return realCharges.get();
    }

    private Charge decide(ChargeRequest request) {
        String method = request.paymentMethod();
        PaymentProperties.Outcome outcome = switch (method == null ? "" : method) {
            case "tok_success" -> PaymentProperties.Outcome.SUCCESS;
            case "tok_decline" -> PaymentProperties.Outcome.DECLINE;
            case "tok_timeout" -> PaymentProperties.Outcome.TIMEOUT;
            case "" -> properties.mock().defaultOutcome();
            default -> null; // unknown token
        };
        if (outcome == null) {
            return new Charge(ChargeResult.declined("unknown_payment_method"), new AtomicBoolean(false));
        }
        return switch (outcome) {
            case DECLINE -> new Charge(ChargeResult.declined("card_declined"), new AtomicBoolean(false));
            case SUCCESS -> new Charge(processed(request), new AtomicBoolean(false));
            case TIMEOUT -> new Charge(processed(request), new AtomicBoolean(true));
        };
    }

    private ChargeResult processed(ChargeRequest request) {
        realCharges.incrementAndGet();
        log.info("Mock provider: charged {} cents for key={}", request.amountCents(), request.idempotencyKey());
        return ChargeResult.succeeded("mock_ch_" + Integer.toHexString(request.idempotencyKey().hashCode()));
    }

    private static void pause(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
