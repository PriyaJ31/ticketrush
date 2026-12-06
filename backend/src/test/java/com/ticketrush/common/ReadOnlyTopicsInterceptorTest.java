package com.ticketrush.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

/** Pure unit test of the WebSocket guard. */
class ReadOnlyTopicsInterceptorTest {

    private final ReadOnlyTopicsInterceptor interceptor = new ReadOnlyTopicsInterceptor();

    private static Message<byte[]> frame(StompCommand command, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        if (destination != null) {
            accessor.setDestination(destination);
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    @Test
    void subscribingToASeatTopicIsAllowed() {
        Message<byte[]> message = frame(StompCommand.SUBSCRIBE, "/topic/events/42/seats");

        assertThat(interceptor.preSend(message, null)).isSameAs(message);
    }

    @Test
    void subscribingToAnythingElseIsRejected() {
        for (String destination : new String[] {"/topic/secret", "/topic/events/abc/seats", "/topic/events/1/seats/x",
                "/topic/events/1", "/queue/anything", ""}) {
            assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, destination), null))
                    .as(destination).isInstanceOf(MessagingException.class);
        }
        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    void clientsCanNeverSend() {
        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SEND, "/topic/events/42/seats"), null))
                .isInstanceOf(MessagingException.class);
        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SEND, "/app/anything"), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    void connectAndDisconnectPassThrough() {
        Message<byte[]> connect = frame(StompCommand.CONNECT, null);
        Message<byte[]> disconnect = frame(StompCommand.DISCONNECT, null);

        assertThat(interceptor.preSend(connect, null)).isSameAs(connect);
        assertThat(interceptor.preSend(disconnect, null)).isSameAs(disconnect);
    }
}
