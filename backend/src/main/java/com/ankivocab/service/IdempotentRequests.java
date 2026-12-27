package com.ankivocab.service;

import com.ankivocab.exception.ConflictException;
import com.ankivocab.exception.UnusableRequestException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Makes a request safe to repeat. The client sends an Idempotency-Key of its choice. If the same key arrives
 * again, the work is not done twice: the client gets the stored answer of the first request.
 */
@Service
public class IdempotentRequests {

    private static final Duration KEEP = Duration.ofHours(24);
    /** After this time, a request without an answer was probably cut off by a restart. */
    private static final Duration GIVE_UP = Duration.ofMinutes(5);

    /** The answer, and whether it is the stored one of an earlier request. */
    public record Answer<T>(T body, boolean repeated) {
    }

    private record Stored(String requestHash, String response, OffsetDateTime createdAt) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final CurrentUser currentUser;

    public IdempotentRequests(JdbcClient jdbc, JsonMapper json, CurrentUser currentUser) {
        this.jdbc = jdbc;
        this.json = json;
        this.currentUser = currentUser;
    }

    /**
     * @param key       null if the client did not send one; then the work is simply done
     * @param operation what the request does, for example "send deck 5 to Anki"
     */
    public <T> Answer<T> run(String key, String operation, Object request, Class<T> type, Supplier<T> work) {
        if (key == null) {
            return new Answer<>(work.get(), false);
        }
        Long userId = currentUser.get().getId();
        String hash = hash(operation + "\n" + json.writeValueAsString(request));
        if (!claim(userId, key, hash)) {
            Stored stored = find(userId, key);
            if (!stored.requestHash().equals(hash)) {
                throw new UnusableRequestException(
                        "This Idempotency-Key was already used for a different request. Choose a new one");
            }
            if (stored.response() != null) {
                return new Answer<>(json.readValue(stored.response(), type), true);
            }
            if (!takeOver(userId, key, stored)) {
                throw new ConflictException("The first request with this Idempotency-Key is still being processed");
            }
        }
        T result;
        try {
            result = work.get();
        } catch (RuntimeException e) {
            // Nothing to remember, so that the client can try again with the same key.
            jdbc.sql("delete from idempotency_keys where user_id = ? and key = ?").params(userId, key).update();
            throw e;
        }
        jdbc.sql("update idempotency_keys set response = ? where user_id = ? and key = ?")
                .params(json.writeValueAsString(result), userId, key).update();
        return new Answer<>(result, false);
    }

    public void deleteOld() {
        jdbc.sql("delete from idempotency_keys where created_at < ?").param(ago(KEEP)).update();
    }

    /** The primary key decides: of many requests at the same moment, exactly one gets true. */
    private boolean claim(Long userId, String key, String hash) {
        return jdbc.sql("insert into idempotency_keys (user_id, key, request_hash) values (?, ?, ?) "
                + "on conflict do nothing").params(userId, key, hash).update() == 1;
    }

    private Stored find(Long userId, String key) {
        List<Stored> found = jdbc.sql(
                "select request_hash, response, created_at from idempotency_keys where user_id = ? and key = ?")
                .params(userId, key).query(Stored.class).list();
        if (found.isEmpty()) {
            // The first request failed a moment ago and removed its key.
            throw new ConflictException("The first request with this Idempotency-Key failed. Send it again");
        }
        return found.getFirst();
    }

    private boolean takeOver(Long userId, String key, Stored stored) {
        return stored.createdAt().isBefore(ago(GIVE_UP))
                && jdbc.sql("update idempotency_keys set created_at = now() "
                        + "where user_id = ? and key = ? and created_at = ? and response is null")
                .params(userId, key, stored.createdAt()).update() == 1;
    }

    private static OffsetDateTime ago(Duration duration) {
        return Instant.now().minus(duration).atOffset(ZoneOffset.UTC);
    }

    private static String hash(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
