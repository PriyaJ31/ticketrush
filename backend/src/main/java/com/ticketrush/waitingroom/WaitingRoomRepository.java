package com.ticketrush.waitingroom;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/**
 * All Redis access for the waiting room. Per event:
 * <ul>
 *   <li>{@code waitingroom:{eventId}:queue}: sorted set of user ids, scored by arrival number</li>
 *   <li>{@code waitingroom:{eventId}:seq}: the arrival counter (strict first come, first served)</li>
 *   <li>{@code waitingroom:{eventId}:admitted:{userId}}: an admission pass that expires by itself</li>
 *   <li>{@code waitingroom:{eventId}:gate}: exists while the current admission interval is used up</li>
 * </ul>
 * plus {@code waitingroom:events}, the events that currently have people queueing.
 * The scripts build some key names themselves, which is fine for one Redis but not for Redis Cluster.
 */
@Repository
public class WaitingRoomRepository {

    /** Where a user stands. {@code value} is the pass's remaining millis, or the 0-based place in the queue. */
    record Place(QueueStatus status, long value) {
    }

    private static final String EVENTS_KEY = "waitingroom:events";

    /** Looks a user up and optionally joins them. Atomic, so admission cannot happen halfway through. */
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> LOOK_UP_OR_JOIN = RedisScript.of("""
            local pass = redis.call('PTTL', KEYS[1])
            if pass > 0 then
                return {1, pass}
            end
            local rank = redis.call('ZRANK', KEYS[2], ARGV[1])
            if not rank then
                if ARGV[3] ~= '1' then
                    return {0, 0}
                end
                redis.call('ZADD', KEYS[2], redis.call('INCR', KEYS[3]), ARGV[1])
                redis.call('SADD', KEYS[4], ARGV[2])
                rank = redis.call('ZRANK', KEYS[2], ARGV[1])
            end
            return {2, rank}
            """, List.class);

    /**
     * Admits the next batch from the front of the queue, at most once per interval. The gate lives in Redis, so
     * the rate stays the same however many API instances are running their schedulers.
     */
    private static final RedisScript<Long> ADMIT_NEXT = RedisScript.of("""
            local admitted = 0
            if redis.call('ZCARD', KEYS[1]) > 0 and redis.call('SET', KEYS[2], '1', 'NX', 'PX', ARGV[2]) then
                local popped = redis.call('ZPOPMIN', KEYS[1], ARGV[1])
                for i = 1, #popped, 2 do
                    redis.call('SET', ARGV[4] .. popped[i], '1', 'PX', ARGV[3])
                    admitted = admitted + 1
                end
            end
            if redis.call('ZCARD', KEYS[1]) == 0 then
                redis.call('SREM', KEYS[3], ARGV[5])
            end
            return admitted
            """, Long.class);

    private final StringRedisTemplate redis;

    public WaitingRoomRepository(StringRedisTemplate redis) {
        this.redis = redis;
    }

    private static String prefix(Long eventId) {
        return "waitingroom:" + eventId + ":";
    }

    private static String admittedKey(Long eventId, Long userId) {
        return prefix(eventId) + "admitted:" + userId;
    }

    Place lookUp(Long eventId, Long userId, boolean join) {
        List<?> result = redis.execute(LOOK_UP_OR_JOIN,
                List.of(admittedKey(eventId, userId), prefix(eventId) + "queue", prefix(eventId) + "seq", EVENTS_KEY),
                String.valueOf(userId), String.valueOf(eventId), join ? "1" : "0");
        long code = ((Number) result.get(0)).longValue();
        QueueStatus status = code == 1 ? QueueStatus.ADMITTED : code == 2 ? QueueStatus.WAITING : QueueStatus.NOT_JOINED;
        return new Place(status, ((Number) result.get(1)).longValue());
    }

    boolean isAdmitted(Long eventId, Long userId) {
        return Boolean.TRUE.equals(redis.hasKey(admittedKey(eventId, userId)));
    }

    /** Returns how many users were admitted now (0 if the queue is empty or this interval is used up). */
    long admitNext(Long eventId, int batch, Duration interval, Duration passTtl) {
        Long admitted = redis.execute(ADMIT_NEXT,
                List.of(prefix(eventId) + "queue", prefix(eventId) + "gate", EVENTS_KEY),
                String.valueOf(batch), String.valueOf(interval.toMillis()), String.valueOf(passTtl.toMillis()),
                prefix(eventId) + "admitted:", String.valueOf(eventId));
        return admitted == null ? 0 : admitted;
    }

    long totalQueued() {
        return eventsWithQueues().stream()
                .map(eventId -> redis.opsForZSet().zCard(prefix(eventId) + "queue"))
                .mapToLong(size -> size == null ? 0 : size)
                .sum();
    }

    Set<Long> eventsWithQueues() {
        Set<String> ids = redis.opsForSet().members(EVENTS_KEY);
        return ids == null ? Set.of() : ids.stream().map(Long::valueOf).collect(Collectors.toSet());
    }
}
