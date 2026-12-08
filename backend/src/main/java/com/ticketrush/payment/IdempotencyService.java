package com.ticketrush.payment;

import com.ticketrush.common.BadRequestException;
import com.ticketrush.common.RequestInProgressException;
import com.ticketrush.common.ReplayedErrorException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Makes an action safe to retry. The client sends an Idempotency-Key; the first request runs the action and
 * stores its final answer under (user, key); any repeat returns that stored answer without running anything.
 *
 * <p>Only FINAL answers are stored (success, or an error flagged {@link com.ticketrush.common.ApiException#isReplayable}).
 * Anything else (validation errors, timeouts, crashes) releases the key, so a retry gets a fresh attempt.
 * Not transactional: each store call is one atomic statement, and the action runs outside any transaction.
 */
@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);
    private static final Pattern VALID_KEY = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");
    private static final int MAX_ATTEMPTS = 3;

    private final IdempotencyStore store;
    private final IdempotencyProperties properties;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    public IdempotencyService(IdempotencyStore store, IdempotencyProperties properties,
                              JsonMapper jsonMapper, Clock clock) {
        this.store = store;
        this.properties = properties;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /** SHA-256 of a canonical description of the request, used to detect a key reused for a different request. */
    public static String hash(String canonicalRequest) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonicalRequest.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // SHA-256 is required on every JVM
        }
    }

    public <T> IdempotentResult<T> execute(Long userId, String key, String requestHash, Class<T> bodyType,
                                           int successStatus, Supplier<T> action) {
        if (key == null || !VALID_KEY.matcher(key).matches()) {
            throw new BadRequestException("Idempotency-Key must be 8-64 characters: letters, digits, '-' or '_'");
        }
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            Instant now = Instant.now(clock);
            Optional<Long> claimed = store.tryClaim(userId, key, requestHash, now);
            if (claimed.isPresent()) {
                return run(claimed.get(), successStatus, action);
            }
            Optional<IdempotencyStore.Stored> existing = store.find(userId, key);
            if (existing.isEmpty()) {
                continue; // released between our failed claim and our lookup: try to claim again
            }
            IdempotencyStore.Stored stored = existing.get();
            if (!stored.requestHash().equals(requestHash)) {
                throw new IdempotencyKeyReusedException();
            }
            if (stored.completed()) {
                return replay(stored, bodyType);
            }
            boolean abandoned = stored.startedAt().isBefore(now.minus(properties.inProgressTimeout()));
            if (abandoned && store.takeOver(stored.id(), stored.startedAt(), now)) {
                log.warn("Taking over abandoned idempotent request id={} userId={}", stored.id(), userId);
                return run(stored.id(), successStatus, action);
            }
            throw new RequestInProgressException(
                    "A request with this Idempotency-Key is still being processed. Retry in a moment.");
        }
        throw new RequestInProgressException("Could not process this Idempotency-Key right now. Retry in a moment.");
    }

    private <T> IdempotentResult<T> run(long recordId, int successStatus, Supplier<T> action) {
        T body;
        try {
            body = action.get();
        } catch (com.ticketrush.common.ApiException e) {
            if (e.isReplayable()) {
                store.complete(recordId, e.getStatus().value(), e.getMessage(), Instant.now(clock));
            } else {
                store.release(recordId);
            }
            throw e;
        } catch (RuntimeException e) {
            store.release(recordId);
            throw e;
        }
        store.complete(recordId, successStatus, jsonMapper.writeValueAsString(body), Instant.now(clock));
        return new IdempotentResult<>(successStatus, body, false);
    }

    private <T> IdempotentResult<T> replay(IdempotencyStore.Stored stored, Class<T> bodyType) {
        int status = stored.responseStatus();
        if (status >= 400) {
            throw new ReplayedErrorException(HttpStatus.valueOf(status), stored.responseBody());
        }
        return new IdempotentResult<>(status, jsonMapper.readValue(stored.responseBody(), bodyType), true);
    }
}
