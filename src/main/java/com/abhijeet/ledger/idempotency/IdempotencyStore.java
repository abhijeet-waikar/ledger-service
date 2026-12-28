package com.abhijeet.ledger.idempotency;

import com.abhijeet.ledger.common.LedgerException;
import com.abhijeet.ledger.common.LedgerProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis fast path for Idempotency-Key handling (the same idea Stripe uses).
 *
 * <p>Redis is NOT the source of truth: the UNIQUE (tenant_id, idempotency_key) constraint in Postgres
 * is. Redis adds two things the database alone cannot cheaply give: (1) replay a completed response
 * without touching the DB, (2) reject a concurrent duplicate that is still in flight with 409 instead
 * of making it wait on row locks. If Redis is down we fail OPEN and rely on the database constraint:
 * slower, but never a double-posting.
 */
@Component
public class IdempotencyStore {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyStore.class);

    enum State {
        IN_PROGRESS,
        COMPLETED
    }

    record StoredEntry(State state, String requestHash, String responseJson) {}

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final Duration ttl;
    private final Duration inProgressTtl;
    private final Counter redisUnavailable;

    public IdempotencyStore(StringRedisTemplate redis, ObjectMapper json, LedgerProperties props,
                            MeterRegistry meters) {
        this.redis = redis;
        this.json = json;
        this.ttl = props.idempotency().ttl();
        this.inProgressTtl = props.idempotency().inProgressTtl();
        this.redisUnavailable = meters.counter("ledger.idempotency.redis.unavailable");
    }

    /**
     * Claims the key. Returns a stored response if this exact request already completed, or empty if
     * the caller should go ahead and execute.
     *
     * @throws LedgerException 409 if the same key is still being processed, 422 if reused with a different body
     */
    public <T> Optional<T> begin(String tenantId, String key, String requestHash, Class<T> responseType) {
        try {
            String redisKey = redisKey(tenantId, key);
            Boolean claimed = redis.opsForValue()
                    .setIfAbsent(redisKey, write(new StoredEntry(State.IN_PROGRESS, requestHash, null)), inProgressTtl);
            if (Boolean.TRUE.equals(claimed)) {
                return Optional.empty();
            }
            String existing = redis.opsForValue().get(redisKey);
            if (existing == null) {
                return Optional.empty(); // expired between the two calls; the DB constraint still protects us
            }
            StoredEntry entry = json.readValue(existing, StoredEntry.class);
            if (!entry.requestHash().equals(requestHash)) {
                throw keyReused();
            }
            if (entry.state() == State.IN_PROGRESS) {
                throw LedgerException.conflict(
                        "IDEMPOTENCY_IN_PROGRESS", "A request with this Idempotency-Key is still processing; retry later");
            }
            return Optional.of(json.readValue(entry.responseJson(), responseType));
        } catch (DataAccessException e) {
            failOpen(e);
            return Optional.empty();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupt idempotency record", e);
        }
    }

    public void complete(String tenantId, String key, String requestHash, Object response) {
        try {
            String responseJson = json.writeValueAsString(response);
            redis.opsForValue().set(redisKey(tenantId, key),
                    write(new StoredEntry(State.COMPLETED, requestHash, responseJson)), ttl);
        } catch (DataAccessException e) {
            failOpen(e);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Called when execution failed, so the client can retry with the same key. */
    public void release(String tenantId, String key) {
        try {
            redis.delete(redisKey(tenantId, key));
        } catch (DataAccessException e) {
            failOpen(e);
        }
    }

    public static LedgerException keyReused() {
        return LedgerException.unprocessable(
                "IDEMPOTENCY_KEY_REUSED", "Idempotency-Key was already used with a different request body");
    }

    private void failOpen(DataAccessException e) {
        redisUnavailable.increment();
        log.warn("Redis unavailable for idempotency; relying on database constraint: {}", e.getMessage());
    }

    private String write(StoredEntry entry) throws JsonProcessingException {
        return json.writeValueAsString(entry);
    }

    private static String redisKey(String tenantId, String key) {
        return "idem:" + tenantId + ":" + key;
    }
}
