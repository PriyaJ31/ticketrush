package com.ticketrush.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketrush.Concurrently;
import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import com.ticketrush.common.BadRequestException;
import com.ticketrush.common.ConflictException;
import com.ticketrush.common.ReplayedErrorException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** IdempotencyService and IdempotencyStore against a real database. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, TestFixtures.class})
class IdempotencyServiceIntegrationTest {

    record Probe(String value) {
    }

    @Autowired
    private IdempotencyService idempotency;
    @Autowired
    private IdempotencyStore store;
    @Autowired
    private TestFixtures fixtures;

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private IdempotentResult<Probe> run(TestUser user, String key, String requestHash, AtomicInteger runs) {
        return idempotency.execute(user.id(), key, requestHash, Probe.class, 201, () -> {
            runs.incrementAndGet();
            return new Probe("result-" + runs.get());
        });
    }

    @Test
    void firstCallRunsTheActionAndALaterCallReplaysItsResult() {
        TestUser user = fixtures.newUser();
        String key = newKey();
        AtomicInteger runs = new AtomicInteger();

        IdempotentResult<Probe> first = run(user, key, "hash-a", runs);
        IdempotentResult<Probe> second = run(user, key, "hash-a", runs);

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(second.status()).isEqualTo(201);
        assertThat(runs).as("action ran once").hasValue(1);
    }

    @Test
    void sameKeyWithADifferentRequestIsRejectedWithoutRunningAnything() {
        TestUser user = fixtures.newUser();
        String key = newKey();
        AtomicInteger runs = new AtomicInteger();
        run(user, key, "hash-a", runs);

        assertThatThrownBy(() -> run(user, key, "hash-DIFFERENT", runs))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(runs).hasValue(1);
    }

    @Test
    void theSameKeyForTwoUsersIsIndependent() {
        TestUser alice = fixtures.newUser();
        TestUser bob = fixtures.newUser();
        String key = newKey();
        AtomicInteger runs = new AtomicInteger();

        IdempotentResult<Probe> a = run(alice, key, "hash-a", runs);
        IdempotentResult<Probe> b = run(bob, key, "hash-a", runs);

        assertThat(a.replayed()).isFalse();
        assertThat(b.replayed()).as("bob must not see alice's stored answer").isFalse();
        assertThat(runs).hasValue(2);
    }

    @Test
    void malformedKeysAreRejected() {
        TestUser user = fixtures.newUser();
        AtomicInteger runs = new AtomicInteger();

        for (String bad : new String[] {"short", "has spaces in it", "semi;colon-key-1234", "x".repeat(65), ""}) {
            assertThatThrownBy(() -> run(user, bad, "hash-a", runs)).isInstanceOf(BadRequestException.class);
        }
        assertThat(runs).hasValue(0);
    }

    @Test
    void aFinalErrorIsStoredAndReplayedWithTheSameStatusAndMessage() {
        TestUser user = fixtures.newUser();
        String key = newKey();
        AtomicInteger runs = new AtomicInteger();

        for (int i = 0; i < 2; i++) {
            Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() ->
                    idempotency.execute(user.id(), key, "hash-a", Probe.class, 201, () -> {
                        runs.incrementAndGet();
                        throw new PaymentDeclinedException("card_declined");
                    }));
            if (i == 0) {
                assertThat(thrown).isInstanceOf(PaymentDeclinedException.class);
            } else {
                assertThat(thrown).isInstanceOf(ReplayedErrorException.class)
                        .hasMessage("Payment declined: card_declined");
                assertThat(((ReplayedErrorException) thrown).getStatus().value()).isEqualTo(402);
            }
        }
        assertThat(runs).as("action ran once").hasValue(1);
    }

    @Test
    void aNonFinalErrorReleasesTheKeySoARetryGetsAFreshAttempt() {
        TestUser user = fixtures.newUser();
        String key = newKey();
        AtomicInteger runs = new AtomicInteger();

        assertThatThrownBy(() -> idempotency.execute(user.id(), key, "hash-a", Probe.class, 201, () -> {
            runs.incrementAndGet();
            throw new PaymentTimeoutException();
        })).isInstanceOf(PaymentTimeoutException.class);

        IdempotentResult<Probe> retry = run(user, key, "hash-a", runs);

        assertThat(retry.replayed()).isFalse();
        assertThat(runs).as("action ran again").hasValue(2);
    }

    @Test
    void anUnexpectedCrashAlsoReleasesTheKey() {
        TestUser user = fixtures.newUser();
        String key = newKey();
        AtomicInteger runs = new AtomicInteger();

        assertThatThrownBy(() -> idempotency.execute(user.id(), key, "hash-a", Probe.class, 201, () -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(run(user, key, "hash-a", runs).replayed()).isFalse();
    }

    @Test
    void twentyParallelCallsWithOneKeyRunTheActionExactlyOnce() throws Exception {
        TestUser user = fixtures.newUser();
        String key = newKey();
        AtomicInteger runs = new AtomicInteger();

        List<String> outcomes = Concurrently.run(20, i -> () -> {
            try {
                IdempotentResult<Probe> result = idempotency.execute(user.id(), key, "hash-a", Probe.class, 201, () -> {
                    runs.incrementAndGet();
                    pause(300); // long enough that the others arrive while it is still running
                    return new Probe("done");
                });
                return result.replayed() ? "replayed" : "ran";
            } catch (ConflictException e) {
                return "in-progress";
            }
        });

        assertThat(runs).as("the action ran exactly once").hasValue(1);
        assertThat(outcomes.stream().filter("ran"::equals)).hasSize(1);
        assertThat(outcomes).allMatch(o -> o.equals("ran") || o.equals("replayed") || o.equals("in-progress"));
    }

    @Test
    void aFreshInProgressRequestIsNotTakenOver() {
        TestUser user = fixtures.newUser();
        String key = newKey();
        store.tryClaim(user.id(), key, "hash-a", Instant.now()); // another request started just now
        AtomicInteger runs = new AtomicInteger();

        assertThatThrownBy(() -> run(user, key, "hash-a", runs)).isInstanceOf(ConflictException.class);
        assertThat(runs).hasValue(0);
    }

    @Test
    void anAbandonedInProgressRequestIsTakenOverAndRun() {
        TestUser user = fixtures.newUser();
        String key = newKey();
        // A request that started two minutes ago and never finished: the server must have crashed.
        store.tryClaim(user.id(), key, "hash-a", Instant.now().minus(2, ChronoUnit.MINUTES));
        AtomicInteger runs = new AtomicInteger();

        IdempotentResult<Probe> result = run(user, key, "hash-a", runs);

        assertThat(result.replayed()).isFalse();
        assertThat(runs).hasValue(1);
        assertThat(run(user, key, "hash-a", runs).replayed()).as("now completed, so it replays").isTrue();
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
