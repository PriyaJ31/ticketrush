package com.ticketrush.notification;

/** Redis names for the booking-events pipeline. */
public final class BookingEventsStream {

    public static final String STREAM = "stream:booking-events";
    /** Messages that kept failing end up here instead of blocking the pipeline. */
    public static final String DEAD_LETTER_STREAM = STREAM + ":dlq";
    public static final String CONSUMER_GROUP = "notifications";

    private BookingEventsStream() {
    }
}
