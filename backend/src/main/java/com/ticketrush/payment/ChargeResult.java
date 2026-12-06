package com.ticketrush.payment;

public record ChargeResult(Status status, String providerReference, String declineReason) {

    public enum Status {
        SUCCEEDED,
        DECLINED
    }

    public static ChargeResult succeeded(String providerReference) {
        return new ChargeResult(Status.SUCCEEDED, providerReference, null);
    }

    public static ChargeResult declined(String reason) {
        return new ChargeResult(Status.DECLINED, null, reason);
    }
}
