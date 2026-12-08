package com.ticketrush.waitingroom;

import java.time.Instant;

/**
 * @param position             1 = next to be admitted; only while WAITING
 * @param estimatedWaitSeconds only while WAITING
 * @param admissionExpiresAt   only while ADMITTED
 */
public record WaitingRoomStatusResponse(Long eventId, QueueStatus status, Long position,
                                        Long estimatedWaitSeconds, Instant admissionExpiresAt) {
}
