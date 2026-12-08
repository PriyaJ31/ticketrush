package com.ticketrush.common;

import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Token bucket in Redis. Each user's bucket holds up to {@code capacity} tokens and refills continuously; every
 * request spends one. The whole read-refill-spend step is one Lua script, which Redis runs atomically, so parallel
 * requests (even on different API instances) cannot spend the same token twice.
 */
@Component
public class RateLimiter {

    public record Decision(boolean allowed, Duration retryAfter) {
        static final Decision ALLOWED = new Decision(true, Duration.ZERO);
    }

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    /** Returns {allowed (1/0), milliseconds until the next token}. Time comes from Redis, not from the callers. */
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> TAKE_TOKEN = RedisScript.of("""
            local capacity = tonumber(ARGV[1])
            local rate = tonumber(ARGV[2])
            local time = redis.call('TIME')
            local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
            local bucket = redis.call('HMGET', KEYS[1], 'tokens', 'at')
            local tokens = tonumber(bucket[1]) or capacity
            local at = tonumber(bucket[2]) or now
            tokens = math.min(capacity, tokens + math.max(0, now - at) * rate / 1000)
            local allowed = 0
            local wait = 0
            if tokens >= 1 then
                tokens = tokens - 1
                allowed = 1
            else
                wait = math.ceil((1 - tokens) * 1000 / rate)
            end
            redis.call('HSET', KEYS[1], 'tokens', tostring(tokens), 'at', now)
            -- A bucket idle long enough to be full again is the same as no bucket, so let it expire.
            redis.call('PEXPIRE', KEYS[1], math.ceil(capacity * 1000 / rate) + 1000)
            return {allowed, wait}
            """, List.class);

    private final StringRedisTemplate redis;
    private final RateLimitProperties properties;

    public RateLimiter(StringRedisTemplate redis, RateLimitProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    public Decision tryConsume(String userId) {
        try {
            List<?> result = redis.execute(TAKE_TOKEN, List.of("ratelimit:" + userId),
                    String.valueOf(properties.capacity()), String.valueOf(properties.refillPerSecond()));
            boolean allowed = ((Number) result.get(0)).longValue() == 1;
            return new Decision(allowed, Duration.ofMillis(((Number) result.get(1)).longValue()));
        } catch (RuntimeException e) {
            // Fail open: the limiter protects capacity, it is not what keeps bookings correct.
            log.warn("Rate limiter unavailable, allowing the request userId={}", userId, e);
            return Decision.ALLOWED;
        }
    }
}
