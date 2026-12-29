package com.leenex.exam.identity.auth;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Links sent by email. The code is random (256 bits), only its hash is stored, and it works once. */
@Component
class EmailLinks {

    enum Kind { REGISTER, PASSWORD }

    record Link(Kind kind, String email, UUID userId, String displayName, String returnTo, OffsetDateTime ageConfirmedAt) {
    }

    private final JdbcClient jdbc;

    EmailLinks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Saves the link and returns its code. */
    String create(Link link, Duration ttl) {
        String code = LoginRequests.random(32);
        jdbc.sql("""
                INSERT INTO email_link (token_hash, kind, email, user_id, display_name, return_to, age_confirmed_at, expires_at)
                VALUES (:hash, :kind, :email, :user, :name, :returnTo, :age, now() + make_interval(secs => :secs))
                """).param("hash", LoginRequests.sha256(code)).param("kind", link.kind().name()).param("email", link.email())
                .param("user", link.userId()).param("name", link.displayName()).param("returnTo", link.returnTo())
                .param("age", link.ageConfirmedAt()).param("secs", (double) ttl.toSeconds()).update();
        return code;
    }

    /** The link for a code while it still works. Locked until the transaction ends, so it can't be used twice at once. */
    Optional<Link> find(String code) {
        if (code == null || !code.matches("[A-Za-z0-9_-]{43}")) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT * FROM email_link WHERE token_hash = :hash AND expires_at > now() FOR UPDATE")
                .param("hash", LoginRequests.sha256(code))
                .query((rs, n) -> new Link(Kind.valueOf(rs.getString("kind")), rs.getString("email"),
                        rs.getObject("user_id", UUID.class), rs.getString("display_name"), rs.getString("return_to"),
                        rs.getObject("age_confirmed_at", OffsetDateTime.class))).optional();
    }

    /** Every link for this address stops working once one of them was used. */
    void deleteFor(String email) {
        jdbc.sql("DELETE FROM email_link WHERE email = CAST(:email AS citext)").param("email", email).update();
    }
}
