package com.ticketrush.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketrush.Concurrently;
import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** A bucket of 5 that practically never refills during a test, so the expected counts are exact. */
@SpringBootTest(properties = {
        "app.rate-limit.enabled=true",
        "app.rate-limit.capacity=5",
        "app.rate-limit.refill-per-second=0.01"})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestFixtures.class})
class RateLimitIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TestFixtures fixtures;
    @Autowired
    private RateLimiter rateLimiter;
    @Autowired
    private StringRedisTemplate redis;

    private static String newKey() {
        return "test-" + UUID.randomUUID();
    }

    @Test
    void aHundredSimultaneousRequestsSpendExactlyTheBucket() throws Exception {
        String user = newKey();

        List<Boolean> allowed = Concurrently.run(100, i -> () -> rateLimiter.tryConsume(user).allowed());

        assertThat(allowed).filteredOn(Boolean::booleanValue).hasSize(5);
    }

    @Test
    void theRequestAfterTheLimitGets429WithRetryAfter() throws Exception {
        TestUser user = fixtures.newUser();
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(get("/api/bookings").header("Authorization", user.bearer())).andExpect(status().isOk());
        }

        mockMvc.perform(get("/api/bookings").header("Authorization", user.bearer()))
                .andExpect(status().isTooManyRequests())
                // One token at 0.01 per second takes about 100 seconds.
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.path").value("/api/bookings"));
    }

    @Test
    void oneUsersLimitDoesNotAffectAnother() throws Exception {
        TestUser greedy = fixtures.newUser();
        TestUser polite = fixtures.newUser();
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(get("/api/bookings").header("Authorization", greedy.bearer()));
        }

        mockMvc.perform(get("/api/bookings").header("Authorization", polite.bearer())).andExpect(status().isOk());
    }

    @Test
    void anonymousBrowsingIsNotLimited() throws Exception {
        for (int i = 0; i < 20; i++) {
            mockMvc.perform(get("/api/events")).andExpect(status().isOk());
        }
    }

    @Test
    void tokensRefillOverTimeButNeverBeyondTheCapacity() throws Exception {
        RateLimiter fast = new RateLimiter(redis, new RateLimitProperties(true, 2, 5));
        String user = newKey();
        assertThat(fast.tryConsume(user).allowed()).isTrue();
        assertThat(fast.tryConsume(user).allowed()).isTrue();
        RateLimiter.Decision denied = fast.tryConsume(user);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfter()).isBetween(Duration.ofMillis(1), Duration.ofMillis(200));

        Awaitility.await().atMost(Duration.ofSeconds(2)).until(() -> fast.tryConsume(user).allowed());

        // A second of idling would earn 5 tokens, but the bucket only holds 2.
        Thread.sleep(1_000);
        assertThat(fast.tryConsume(user).allowed()).isTrue();
        assertThat(fast.tryConsume(user).allowed()).isTrue();
        assertThat(fast.tryConsume(user).allowed()).isFalse();
    }

    @Test
    void ifRedisFailsTheRequestIsAllowed() {
        StringRedisTemplate broken = mock(StringRedisTemplate.class, invocation -> {
            throw new IllegalStateException("redis down");
        });
        RateLimiter limiter = new RateLimiter(broken, new RateLimitProperties(true, 1, 1));

        assertThat(limiter.tryConsume("anyone").allowed()).isTrue();
    }
}
