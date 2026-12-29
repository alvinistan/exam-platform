package com.leenex.exam.identity.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Locale;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Limits per email address: wrong passwords, and messages sent. Counted the same whether or not an account exists, in
 * its own transaction so that a refused sign-in still counts. The gateway limits each internet address as well.
 */
@Component
class Throttle {

    enum Kind { SIGN_IN, EMAIL }

    private final JdbcClient jdbc;

    Throttle(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Counts one more and says whether it is still within {@code max} for the window that began with the first. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean allow(Kind kind, String email, int max, Duration window) {
        return jdbc.sql("""
                INSERT INTO auth_throttle AS t (kind, key_hash, attempts, window_ends_at)
                VALUES (:kind, :key, 1, now() + make_interval(secs => :secs))
                ON CONFLICT (kind, key_hash) DO UPDATE SET
                    attempts = CASE WHEN t.window_ends_at < now() THEN 1 ELSE LEAST(t.attempts + 1, 1000000) END,
                    window_ends_at = CASE WHEN t.window_ends_at < now() THEN EXCLUDED.window_ends_at ELSE t.window_ends_at END
                RETURNING attempts
                """).param("kind", kind.name()).param("key", key(email)).param("secs", (double) window.toSeconds())
                .query(Integer.class).single() <= max;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void clear(Kind kind, String email) {
        jdbc.sql("DELETE FROM auth_throttle WHERE kind = :kind AND key_hash = :key").param("kind", kind.name())
                .param("key", key(email)).update();
    }

    private static byte[] key(String email) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(email.strip().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
