package com.ticketrush.seat;

import com.ticketrush.common.AppMetrics;
import com.ticketrush.common.ConflictException;
import com.ticketrush.common.NotFoundException;
import com.ticketrush.waitingroom.WaitingRoomService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Business rules for temporary seat holds. The state itself lives in Redis (see SeatHoldRepository). */
@Service
public class SeatHoldService {

    private static final Logger log = LoggerFactory.getLogger(SeatHoldService.class);

    private final SeatRepository seatRepository;
    private final SeatHoldRepository holds;
    private final HoldProperties properties;
    private final SeatUpdatePublisher updates;
    private final WaitingRoomService waitingRoom;
    private final AppMetrics metrics;
    private final Clock clock;

    public SeatHoldService(SeatRepository seatRepository, SeatHoldRepository holds,
                           HoldProperties properties, SeatUpdatePublisher updates,
                           WaitingRoomService waitingRoom, AppMetrics metrics, Clock clock) {
        this.metrics = metrics;
        this.waitingRoom = waitingRoom;
        this.updates = updates;
        this.seatRepository = seatRepository;
        this.holds = holds;
        this.properties = properties;
        this.clock = clock;
    }

    public HoldResponse hold(Long userId, Long eventId, Long seatId) {
        // First, so that users who are still queueing never reach the database.
        waitingRoom.requireAdmitted(userId, eventId);
        Seat seat = seatRepository.findByIdAndEventId(seatId, eventId)
                .orElseThrow(() -> new NotFoundException("Seat " + seatId + " not found for event " + eventId));
        if (seat.getStatus() == SeatStatus.BOOKED) {
            throw new ConflictException("Seat is already booked");
        }
        // Two attempts: the second covers a hold that expired between our failed SET and our GET.
        for (int attempt = 0; attempt < 2; attempt++) {
            if (holds.tryAcquire(eventId, seatId, userId)) {
                metrics.hold(AppMetrics.Hold.ACQUIRED);
                log.info("Seat held eventId={} seatId={} userId={}", eventId, seatId, userId);
                Instant expiresAt = Instant.now(clock).plus(properties.ttl());
                updates.held(eventId, seatId, expiresAt);
                return new HoldResponse(eventId, seatId, expiresAt);
            }
            Optional<Long> holder = holds.findHolder(eventId, seatId);
            if (holder.isPresent()) {
                if (holder.get().equals(userId)) {
                    // Idempotent: holding a seat you already hold just reports the remaining time.
                    return new HoldResponse(eventId, seatId,
                            Instant.now(clock).plus(holds.remainingTtl(eventId, seatId)));
                }
                metrics.hold(AppMetrics.Hold.DENIED);
                log.info("Seat hold denied eventId={} seatId={} userId={}", eventId, seatId, userId);
                throw new ConflictException("Seat is currently held by another user");
            }
        }
        throw new ConflictException("Seat is busy, please try again");
    }

    public void release(Long userId, Long eventId, Long seatId) {
        if (holds.releaseIfOwner(eventId, seatId, userId)) {
            log.info("Seat released eventId={} seatId={} userId={}", eventId, seatId, userId);
            updates.released(eventId, seatId);
            return;
        }
        // Not ours. If nobody holds it the outcome is what the caller wanted anyway; if someone else does, say so.
        if (holds.findHolder(eventId, seatId).isPresent()) {
            throw new ConflictException("You do not hold this seat");
        }
    }

    /** Fails with 409 unless this user currently holds every one of the seats. */
    public void requireHeldBy(Long userId, Long eventId, List<Long> seatIds) {
        Map<Long, Long> holders = holds.findHolders(eventId, seatIds);
        List<Long> notHeld = seatIds.stream().filter(id -> !userId.equals(holders.get(id))).toList();
        if (!notHeld.isEmpty()) {
            throw new ConflictException("Hold missing, expired or owned by someone else for seats: " + notHeld);
        }
    }

    /** Called after a booking is committed. Never throws: a Redis problem here must not fail a paid booking. */
    public void releaseAll(Long userId, Long eventId, List<Long> seatIds) {
        for (Long seatId : seatIds) {
            try {
                holds.releaseIfOwner(eventId, seatId, userId);
            } catch (RuntimeException e) {
                log.warn("Could not release hold eventId={} seatId={}; it will expire on its own", eventId, seatId, e);
            }
        }
    }
}
