package com.ticketrush.booking;

import com.ticketrush.common.ApiException;
import com.ticketrush.payment.PaymentStatus;
import org.springframework.http.HttpStatus;

/**
 * 409. The user paid, but the seats were taken before the booking could be saved (typically the 10-minute hold
 * ran out while paying). The payment is refunded. A final answer, so it is stored and replayed.
 */
public class SeatsLostAfterPaymentException extends ApiException {

    public SeatsLostAfterPaymentException(PaymentStatus paymentStatus) {
        super(HttpStatus.CONFLICT, paymentStatus == PaymentStatus.REFUNDED
                ? "The seats were taken before your payment completed. Your payment has been refunded."
                : "The seats were taken before your payment completed. We could not refund you automatically; "
                        + "our team will refund you.");
    }

    @Override
    public boolean isReplayable() {
        return true;
    }
}
