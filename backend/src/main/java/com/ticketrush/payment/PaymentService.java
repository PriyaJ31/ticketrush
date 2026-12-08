package com.ticketrush.payment;

import com.ticketrush.common.AppMetrics;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Charging and refunding. Deliberately NOT transactional as a whole: the provider call is a network call, and
 * holding a database transaction (and its connection) open while waiting for it would starve the pool.
 * Each repository call below is its own short transaction.
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentRepository paymentRepository;
    private final PaymentGateway gateway;
    private final AppMetrics metrics;
    private final Clock clock;

    public PaymentService(PaymentRepository paymentRepository, PaymentGateway gateway, AppMetrics metrics,
                          Clock clock) {
        this.metrics = metrics;
        this.paymentRepository = paymentRepository;
        this.gateway = gateway;
        this.clock = clock;
    }

    public Optional<PaymentSummary> find(Long userId, String idempotencyKey) {
        return paymentRepository.findByUserIdAndIdempotencyKey(userId, idempotencyKey).map(PaymentSummary::from);
    }

    /**
     * Charges once per (user, key), however many times it is called. A payment already in a final state is
     * returned as is. A PENDING or TIMED_OUT one asks the provider again with the SAME key, which the
     * provider answers with the original result instead of charging a second time.
     *
     * @throws PaymentTimeoutException if the provider did not answer (status saved as TIMED_OUT)
     */
    public PaymentSummary charge(Long userId, String idempotencyKey, int amountCents, String paymentMethod) {
        Payment payment = findOrCreate(userId, idempotencyKey, amountCents);
        if (payment.getStatus() != PaymentStatus.PENDING && payment.getStatus() != PaymentStatus.TIMED_OUT) {
            return PaymentSummary.from(payment);
        }
        try {
            // Use the amount stored on first contact, never a new one.
            ChargeResult result = gateway.charge(new ChargeRequest(
                    gatewayKey(userId, idempotencyKey), payment.getAmountCents(), paymentMethod));
            Instant now = Instant.now(clock);
            if (result.status() == ChargeResult.Status.SUCCEEDED) {
                payment.markSucceeded(result.providerReference(), now);
            } else {
                payment.markDeclined(result.declineReason(), now);
            }
        } catch (PaymentGatewayTimeoutException e) {
            payment.markTimedOut(Instant.now(clock));
            paymentRepository.save(payment);
            metrics.payment(AppMetrics.Payment.TIMED_OUT);
            log.warn("Payment provider timed out paymentId={}; outcome unknown", payment.getId());
            throw new PaymentTimeoutException();
        }
        paymentRepository.save(payment);
        metrics.payment(payment.getStatus() == PaymentStatus.SUCCEEDED
                ? AppMetrics.Payment.SUCCEEDED : AppMetrics.Payment.DECLINED);
        log.info("Payment {} paymentId={} userId={}", payment.getStatus(), payment.getId(), userId);
        return PaymentSummary.from(payment);
    }

    /**
     * Gives the money back. Idempotent. If the provider fails the refund, the status becomes REFUND_FAILED
     * (and is logged as an error) instead of throwing: the caller is already handling a failure.
     */
    public PaymentStatus refund(Long paymentId) {
        Payment payment = paymentRepository.findById(paymentId).orElseThrow();
        if (payment.getStatus() == PaymentStatus.REFUNDED) {
            return PaymentStatus.REFUNDED;
        }
        if (payment.getStatus() != PaymentStatus.SUCCEEDED && payment.getStatus() != PaymentStatus.REFUND_FAILED) {
            throw new IllegalStateException("Cannot refund a payment in state " + payment.getStatus());
        }
        try {
            gateway.refund(payment.getProviderReference());
            payment.markRefunded(Instant.now(clock));
            metrics.payment(AppMetrics.Payment.REFUNDED);
            log.info("Payment refunded paymentId={}", paymentId);
        } catch (RuntimeException e) {
            payment.markRefundFailed(Instant.now(clock));
            metrics.payment(AppMetrics.Payment.REFUND_FAILED);
            log.error("REFUND FAILED paymentId={}: needs manual follow-up", paymentId, e);
        }
        return paymentRepository.save(payment).getStatus();
    }

    private Payment findOrCreate(Long userId, String idempotencyKey, int amountCents) {
        return paymentRepository.findByUserIdAndIdempotencyKey(userId, idempotencyKey).orElseGet(() -> {
            try {
                return paymentRepository.saveAndFlush(new Payment(userId, idempotencyKey, amountCents,
                        Instant.now(clock)));
            } catch (DataIntegrityViolationException e) {
                // Another request created it between our lookup and insert; the unique constraint decided.
                return paymentRepository.findByUserIdAndIdempotencyKey(userId, idempotencyKey)
                        .orElseThrow(() -> e);
            }
        });
    }

    /** The key the provider sees: includes the user so two users' identical keys never collide there. */
    private static String gatewayKey(Long userId, String idempotencyKey) {
        return "u" + userId + "-" + idempotencyKey;
    }
}
