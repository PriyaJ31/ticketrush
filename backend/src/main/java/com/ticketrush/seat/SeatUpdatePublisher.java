package com.ticketrush.seat;

import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * Pushes seat changes to browsers. Best effort by design: the seat map is a view of state and a page refresh fixes
 * any miss, so a failure here is logged and swallowed. It must never fail the hold or booking that triggered it.
 * (Notifications are different: those must not be lost, which is why they use the outbox instead.)
 */
@Component
public class SeatUpdatePublisher {

    private static final Logger log = LoggerFactory.getLogger(SeatUpdatePublisher.class);

    private final SimpMessagingTemplate messagingTemplate;

    public SeatUpdatePublisher(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    public static String topic(Long eventId) {
        return "/topic/events/" + eventId + "/seats";
    }

    public void held(Long eventId, Long seatId, Instant expiresAt) {
        send(new SeatUpdateMessage(eventId, seatId, SeatAvailability.HELD, expiresAt));
    }

    public void released(Long eventId, Long seatId) {
        send(new SeatUpdateMessage(eventId, seatId, SeatAvailability.AVAILABLE, null));
    }

    public void booked(Long eventId, List<Long> seatIds) {
        seatIds.forEach(seatId -> send(new SeatUpdateMessage(eventId, seatId, SeatAvailability.BOOKED, null)));
    }

    private void send(SeatUpdateMessage message) {
        try {
            messagingTemplate.convertAndSend(topic(message.eventId()), message);
        } catch (RuntimeException e) {
            log.warn("Could not broadcast seat update eventId={} seatId={}", message.eventId(), message.seatId(), e);
        }
    }
}
