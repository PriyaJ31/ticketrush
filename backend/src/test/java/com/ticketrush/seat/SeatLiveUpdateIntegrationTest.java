package com.ticketrush.seat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestEvent;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import java.lang.reflect.Type;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

/**
 * A REAL STOMP client over a real WebSocket against the running app (random port), watching the live seat map
 * while holds and bookings happen over HTTP.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestFixtures.class})
class SeatLiveUpdateIntegrationTest {

    private static final Duration WAIT = Duration.ofSeconds(5);

    @Value("${local.server.port}")
    private int port;
    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TestFixtures fixtures;
    @Autowired
    @Qualifier("simpleBrokerMessageHandler")
    private SimpleBrokerMessageHandler broker;

    private final List<StompSession> sessions = new ArrayList<>();

    @AfterEach
    void closeSessions() {
        sessions.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
    }

    /** Connects with no token at all: the seat map is public. */
    private StompSession connect() throws Exception {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new StringMessageConverter() {
            {
                addSupportedMimeTypes(MimeTypeUtils.APPLICATION_JSON);
            }
        });
        StompSession session = client.connectAsync("ws://localhost:" + port + "/ws",
                new StompSessionHandlerAdapter() { }).get(10, TimeUnit.SECONDS);
        sessions.add(session);
        return session;
    }

    /** Subscribes, then waits until the broker has registered it, so no later event can be missed. */
    private BlockingQueue<String> subscribe(StompSession session, Long eventId, int expectedSubscribers)
            throws Exception {
        BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        session.subscribe(SeatUpdatePublisher.topic(eventId), new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return String.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                messages.add((String) payload);
            }
        });
        Awaitility.await().atMost(WAIT).untilAsserted(
                () -> assertThat(subscribers(eventId)).isEqualTo(expectedSubscribers));
        return messages;
    }

    private BlockingQueue<String> subscribe(StompSession session, Long eventId) throws Exception {
        return subscribe(session, eventId, 1);
    }

    private int subscribers(Long eventId) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        accessor.setDestination(SeatUpdatePublisher.topic(eventId));
        return broker.getSubscriptionRegistry()
                .findSubscriptions(MessageBuilder.createMessage("", accessor.getMessageHeaders()))
                .values().stream().mapToInt(List::size).sum();
    }

    private String next(BlockingQueue<String> messages) throws InterruptedException {
        String message = messages.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
        assertThat(message).as("a seat update within " + WAIT).isNotNull();
        return message;
    }

    private void hold(TestUser user, TestEvent event, int seatIndex) throws Exception {
        mockMvc.perform(post("/api/events/" + event.id() + "/seats/" + event.seatId(seatIndex) + "/hold")
                .header("Authorization", user.bearer())).andExpect(status().isOk());
    }

    @Test
    void holdingASeatIsBroadcastAsHeldWithItsExpiry() throws Exception {
        TestEvent event = fixtures.newEvent(2);
        TestUser user = fixtures.newUser();
        BlockingQueue<String> updates = subscribe(connect(), event.id());

        hold(user, event, 1);

        String message = next(updates);
        assertThat((Number) JsonPath.read(message, "$.eventId")).isEqualTo(event.id().intValue());
        assertThat((Number) JsonPath.read(message, "$.seatId")).isEqualTo(event.seatId(1).intValue());
        assertThat((String) JsonPath.read(message, "$.status")).isEqualTo("HELD");
        assertThat((String) JsonPath.read(message, "$.expiresAt")).isNotBlank();
    }

    @Test
    void releasingASeatIsBroadcastAsAvailable() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        hold(user, event, 0);
        BlockingQueue<String> updates = subscribe(connect(), event.id());

        mockMvc.perform(delete("/api/events/" + event.id() + "/seats/" + event.seatId(0) + "/hold")
                .header("Authorization", user.bearer())).andExpect(status().isNoContent());

        String message = next(updates);
        assertThat((String) JsonPath.read(message, "$.status")).isEqualTo("AVAILABLE");
        assertThat((Object) JsonPath.read(message, "$.expiresAt")).isNull();
    }

    @Test
    void aBookingIsBroadcastAsBookedForEverySeat() throws Exception {
        TestEvent event = fixtures.newEvent(2);
        TestUser user = fixtures.newUser();
        hold(user, event, 0);
        hold(user, event, 1);
        BlockingQueue<String> updates = subscribe(connect(), event.id());

        mockMvc.perform(post("/api/bookings").header("Authorization", user.bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":" + event.id() + ",\"seatIds\":[" + event.seatId(0) + ","
                                + event.seatId(1) + "]}"))
                .andExpect(status().isCreated());

        List<String> statuses = new ArrayList<>();
        List<Integer> seatIds = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            String message = next(updates);
            statuses.add(JsonPath.read(message, "$.status"));
            seatIds.add(JsonPath.read(message, "$.seatId"));
        }
        assertThat(statuses).containsOnly("BOOKED");
        assertThat(seatIds).containsExactlyInAnyOrder(event.seatId(0).intValue(), event.seatId(1).intValue());
    }

    @Test
    void everyConnectedClientSeesTheSameUpdate() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        BlockingQueue<String> first = subscribe(connect(), event.id());
        BlockingQueue<String> second = subscribe(connect(), event.id(), 2);

        hold(user, event, 0);

        assertThat((String) JsonPath.read(next(first), "$.status")).isEqualTo("HELD");
        assertThat((String) JsonPath.read(next(second), "$.status")).isEqualTo("HELD");
    }

    @Test
    void anotherEventsTopicReceivesNothing() throws Exception {
        TestEvent watched = fixtures.newEvent(1);
        TestEvent other = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        BlockingQueue<String> updates = subscribe(connect(), watched.id());

        hold(user, other, 0);

        assertThat(updates.poll(700, TimeUnit.MILLISECONDS)).as("no update for a different event").isNull();
    }

    @Test
    void aClientCannotPublishAFakeUpdateAndIsDisconnectedForTrying() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        BlockingQueue<String> victim = subscribe(connect(), event.id());
        StompSession attacker = connect();

        attacker.send(SeatUpdatePublisher.topic(event.id()),
                "{\"eventId\":" + event.id() + ",\"seatId\":1,\"status\":\"BOOKED\"}");

        Awaitility.await().atMost(WAIT).until(() -> !attacker.isConnected());
        assertThat(victim.poll(500, TimeUnit.MILLISECONDS)).as("the fake update was not rebroadcast").isNull();
    }

    @Test
    void aClientCannotSubscribeToAnArbitraryTopic() throws Exception {
        StompSession session = connect();

        session.subscribe("/topic/secret", new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return String.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) { }
        });

        Awaitility.await().atMost(WAIT).until(() -> !session.isConnected());
    }
}
