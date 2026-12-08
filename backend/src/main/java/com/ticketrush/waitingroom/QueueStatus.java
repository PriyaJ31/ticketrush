package com.ticketrush.waitingroom;

public enum QueueStatus {
    /** The waiting room is switched off: hold seats straight away. */
    NOT_REQUIRED,
    /** Not in the queue (never joined, or the pass expired). */
    NOT_JOINED,
    WAITING,
    ADMITTED
}
