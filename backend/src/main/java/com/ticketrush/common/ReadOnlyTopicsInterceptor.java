package com.ticketrush.common;

import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;

/**
 * Makes the WebSocket a one-way broadcast. By default Spring lets a connected client SEND to any broker topic and
 * re-broadcasts it to everyone, which would let anyone fake "seat 5 is booked". Here clients may only SUBSCRIBE,
 * and only to a seat topic. Anything else is rejected and the client's connection is closed.
 */
public class ReadOnlyTopicsInterceptor implements ChannelInterceptor {

    private static final Logger log = LoggerFactory.getLogger(ReadOnlyTopicsInterceptor.class);
    private static final Pattern SEAT_TOPIC = Pattern.compile("^/topic/events/\\d+/seats$");

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
        StompCommand command = accessor.getCommand();
        if (StompCommand.SEND.equals(command)) {
            log.warn("Rejected client SEND to {}", accessor.getDestination());
            throw new MessagingException("Clients cannot publish");
        }
        if (StompCommand.SUBSCRIBE.equals(command)
                && (accessor.getDestination() == null || !SEAT_TOPIC.matcher(accessor.getDestination()).matches())) {
            log.warn("Rejected SUBSCRIBE to {}", accessor.getDestination());
            throw new MessagingException("Subscription not allowed");
        }
        return message;
    }
}
