package com.leenex.exam.assessment.guest;

import com.leenex.exam.assessment.config.AssessmentProperties;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import com.leenex.exam.platform.web.UuidV7;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Guest visits (Phase 10). A visit is identified by an opaque random token that only the guest's browser holds; the
 * database keeps its SHA-256 hash, so a database copy can't be used to act as a guest. Nothing about the device or
 * network address is stored.
 */
@Component
public class GuestSessions {

    /** A visit. {@code open}: it can still start attempts. */
    public record Visit(UUID id, OffsetDateTime createdAt, OffsetDateTime expiresAt, int attemptsUsed, int maxAttempts,
                        boolean open) {

        public int attemptsLeft() {
            return Math.max(0, maxAttempts - attemptsUsed);
        }
    }

    public record Created(String token, Visit visit) {
    }

    private static final int TOKEN_BYTES = 32;

    private final JdbcClient jdbc;
    private final Clock clock;
    private final AssessmentProperties.Guest settings;
    private final SecureRandom random = new SecureRandom();

    public GuestSessions(JdbcClient jdbc, Clock clock, AssessmentProperties properties) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.settings = properties.guest();
    }

    public AssessmentProperties.Guest settings() {
        return settings;
    }

    public Created create() {
        if (!settings.enabled()) {
            throw new ApiException(ProblemCode.NOT_FOUND, "Guest exams are not available. Sign in to take exams.");
        }
        byte[] raw = new byte[TOKEN_BYTES];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        UUID id = UuidV7.generate();
        OffsetDateTime now = now();
        jdbc.sql("""
                INSERT INTO guest_session (id, token_hash, created_at, expires_at, max_attempts)
                VALUES (:id, :hash, :now, :expires, :max)
                """).param("id", id).param("hash", hash(token)).param("now", now)
                .param("expires", now.plus(settings.visitLength())).param("max", settings.attemptsPerVisit()).update();
        return new Created(token, find(id).orElseThrow());
    }

    /** The visit a token belongs to (also an ended one, so its results can still be read), or a 401 problem. */
    public Visit require(String token) {
        if (!settings.enabled()) {
            throw new ApiException(ProblemCode.NOT_FOUND, "Guest exams are not available. Sign in to take exams.");
        }
        if (token == null || token.isBlank() || token.length() > 100) {
            throw invalid();
        }
        return jdbc.sql(SELECT + " WHERE token_hash = :hash").param("hash", hash(token.strip())).param("now", now())
                .query(GuestSessions::map).optional().orElseThrow(GuestSessions::invalid);
    }

    public Optional<Visit> find(UUID id) {
        return jdbc.sql(SELECT + " WHERE id = :id").param("id", id).param("now", now()).query(GuestSessions::map)
                .optional();
    }

    /**
     * Counts one attempt against the visit. Runs in the caller's transaction, with the attempt's insert, so a start
     * that fails isn't counted. False when the visit has ended or has no attempts left.
     */
    public boolean useAttempt(UUID visitId) {
        return jdbc.sql("""
                UPDATE guest_session SET attempts_used = attempts_used + 1
                WHERE id = :id AND attempts_used < max_attempts AND expires_at > :now
                """).param("id", visitId).param("now", now()).update() == 1;
    }

    /** Deletes visits (and, with them, their attempts) that began more than {@code keepFor} ago. */
    public int deleteOld() {
        return jdbc.sql("""
                DELETE FROM guest_session WHERE id IN
                    (SELECT id FROM guest_session WHERE created_at < :before ORDER BY created_at LIMIT 500)
                """).param("before", now().minus(settings.keepFor())).update();
    }

    private static final String SELECT = """
            SELECT id, created_at, expires_at, attempts_used, max_attempts, expires_at > :now AS open FROM guest_session
            """;

    private static Visit map(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Visit(rs.getObject("id", UUID.class), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("expires_at", OffsetDateTime.class), rs.getInt("attempts_used"), rs.getInt("max_attempts"),
                rs.getBoolean("open"));
    }

    static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static ApiException invalid() {
        return new ApiException(ProblemCode.GUEST_SESSION_INVALID,
                "Your guest visit has ended. Start a new one, or sign in to keep your results.");
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    }
}
