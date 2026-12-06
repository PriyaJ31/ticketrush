package com.ticketrush.seat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.SimpMessagingTemplate;

/** Pure unit test: no Spring, no Docker. */
class SeatUpdatePublisherTest {

    private final SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
    private final SeatUpdatePublisher publisher = new SeatUpdatePublisher(template);

    private SeatUpdateMessage captureSingleMessage(String expectedTopic) {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(template).convertAndSend(org.mockito.ArgumentMatchers.eq(expectedTopic), payload.capture());
        return (SeatUpdateMessage) payload.getValue();
    }

    @Test
    void heldGoesToTheEventTopicWithAnExpiry() {
        Instant expiresAt = Instant.parse("2030-01-01T00:10:00Z");

        publisher.held(7L, 3L, expiresAt);

        assertThat(captureSingleMessage("/topic/events/7/seats"))
                .isEqualTo(new SeatUpdateMessage(7L, 3L, SeatAvailability.HELD, expiresAt));
    }

    @Test
    void releasedIsAvailableWithNoExpiry() {
        publisher.released(7L, 3L);

        assertThat(captureSingleMessage("/topic/events/7/seats"))
                .isEqualTo(new SeatUpdateMessage(7L, 3L, SeatAvailability.AVAILABLE, null));
    }

    @Test
    void bookedSendsOneMessagePerSeat() {
        publisher.booked(7L, List.of(1L, 2L, 3L));

        verify(template, times(3)).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void aBrokenBroadcastNeverFailsTheCaller() {
        doThrow(new MessagingException("broker down")).when(template).convertAndSend(anyString(), any(Object.class));

        assertThatCode(() -> {
            publisher.held(7L, 3L, Instant.now());
            publisher.released(7L, 3L);
            publisher.booked(7L, List.of(1L, 2L));
        }).doesNotThrowAnyException();
    }
}
