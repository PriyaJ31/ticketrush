package com.ticketrush.seat;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/**
 * All Redis access for seat holds. One key per seat: {@code seat:{eventId}:{seatId}} = holder's user id.
 * Redis expires the key by itself, so an abandoned hold frees the seat without any cleanup job.
 */
@Repository
public class SeatHoldRepository {

    /** Delete the key only if it still holds OUR user id. Runs atomically inside Redis. */
    private static final RedisScript<Long> RELEASE_IF_OWNER = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final HoldProperties properties;

    public SeatHoldRepository(StringRedisTemplate redis, HoldProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    static String key(Long eventId, Long seatId) {
        return "seat:" + eventId + ":" + seatId;
    }

    /** SET key userId NX EX ttl: succeeds only if nobody holds the seat, in a single atomic command. */
    public boolean tryAcquire(Long eventId, Long seatId, Long userId) {
        return Boolean.TRUE.equals(
                redis.opsForValue().setIfAbsent(key(eventId, seatId), String.valueOf(userId), properties.ttl()));
    }

    public Optional<Long> findHolder(Long eventId, Long seatId) {
        String value = redis.opsForValue().get(key(eventId, seatId));
        return Optional.ofNullable(value).map(Long::valueOf);
    }

    /** Holder of each held seat, fetched with one MGET. Seats nobody holds are absent from the result. */
    public Map<Long, Long> findHolders(Long eventId, List<Long> seatIds) {
        Map<Long, Long> holders = new HashMap<>();
        if (seatIds.isEmpty()) {
            return holders;
        }
        List<String> values = redis.opsForValue()
                .multiGet(seatIds.stream().map(id -> key(eventId, id)).toList());
        for (int i = 0; values != null && i < values.size(); i++) {
            if (values.get(i) != null) {
                holders.put(seatIds.get(i), Long.valueOf(values.get(i)));
            }
        }
        return holders;
    }

    public Duration remainingTtl(Long eventId, Long seatId) {
        Long millis = redis.getExpire(key(eventId, seatId), TimeUnit.MILLISECONDS);
        return millis == null || millis < 0 ? Duration.ZERO : Duration.ofMillis(millis);
    }

    /** Returns true if the hold existed and belonged to this user, and is now gone. */
    public boolean releaseIfOwner(Long eventId, Long seatId, Long userId) {
        Long deleted = redis.execute(RELEASE_IF_OWNER, List.of(key(eventId, seatId)), String.valueOf(userId));
        return deleted != null && deleted > 0;
    }
}
