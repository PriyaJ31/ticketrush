package com.ticketrush;

import com.ticketrush.auth.JwtService;
import com.ticketrush.auth.User;
import com.ticketrush.auth.UserRepository;
import com.ticketrush.event.Event;
import com.ticketrush.event.EventRepository;
import com.ticketrush.payment.Payment;
import com.ticketrush.payment.PaymentRepository;
import com.ticketrush.seat.Seat;
import com.ticketrush.seat.SeatRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;

/**
 * Creates test data directly in the database. Every call makes brand-new rows, so tests never share
 * events, seats or users and can run in any order against the same containers.
 */
@TestComponent
public class TestFixtures {

    public record TestUser(Long id, String bearer) {
    }

    public record TestEvent(Event event, List<Seat> seats) {
        public Long id() {
            return event.getId();
        }

        public Long seatId(int index) {
            return seats.get(index).getId();
        }
    }

    private final UserRepository userRepository;
    private final EventRepository eventRepository;
    private final SeatRepository seatRepository;
    private final PaymentRepository paymentRepository;
    private final JwtService jwtService;

    public TestFixtures(UserRepository userRepository, EventRepository eventRepository,
                        SeatRepository seatRepository, PaymentRepository paymentRepository,
                        JwtService jwtService) {
        this.paymentRepository = paymentRepository;
        this.userRepository = userRepository;
        this.eventRepository = eventRepository;
        this.seatRepository = seatRepository;
        this.jwtService = jwtService;
    }

    /** A user plus a valid token. The password hash is a dummy: these users never log in with a password. */
    public TestUser newUser() {
        User user = userRepository.save(new User("fx-" + UUID.randomUUID() + "@example.com",
                "not-a-real-hash", "Fixture User", Instant.now()));
        return new TestUser(user.getId(), "Bearer " + jwtService.issueToken(user).accessToken());
    }

    public List<TestUser> newUsers(int count) {
        List<TestUser> users = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            users.add(newUser());
        }
        return users;
    }

    /** A payment that already SUCCEEDED, for tests that call the database booking step directly. */
    public Long newPayment(TestUser user, int amountCents) {
        Payment payment = new Payment(user.id(), UUID.randomUUID().toString(), amountCents, Instant.now());
        payment.markSucceeded("fixture_ref", Instant.now());
        return paymentRepository.save(payment).getId();
    }

    /** An event with {@code seatCount} seats in row "A", numbered 1..seatCount, all AVAILABLE. */
    public TestEvent newEvent(int seatCount) {
        Event event = eventRepository.save(new Event("Fixture " + UUID.randomUUID(), "Test Hall", "desc",
                Instant.now().plusSeconds(86_400), Instant.now()));
        List<Seat> seats = new ArrayList<>();
        for (int n = 1; n <= seatCount; n++) {
            seats.add(new Seat(event.getId(), "A", n, 5_000));
        }
        return new TestEvent(event, seatRepository.saveAll(seats));
    }
}
