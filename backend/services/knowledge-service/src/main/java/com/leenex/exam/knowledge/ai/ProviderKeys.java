package com.leenex.exam.knowledge.ai;

import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Provider keys saved in Admin → AI settings (V21). A saved key is used instead of the environment's; removing it goes
 * back to the environment's. Keys are encrypted by {@link KeyVault}, read for each AI call, and never returned: only
 * their last four characters.
 */
@Component
public class ProviderKeys {

    /** What the settings page may see of a saved key. */
    public record Saved(String keyHint, String baseUrl, String name, OffsetDateTime updatedAt) {
    }

    private record Row(byte[] ciphertext, byte[] nonce, String hint, String baseUrl, String name, OffsetDateTime at) {
    }

    private final JdbcClient jdbc;
    private final KeyVault vault;

    public ProviderKeys(JdbcClient jdbc, KeyVault vault) {
        this.jdbc = jdbc;
        this.vault = vault;
    }

    private Optional<Row> row(Provider p) {
        return jdbc.sql("SELECT ciphertext, nonce, key_hint, base_url, name, updated_at FROM ai_provider_key WHERE provider = :p")
                .param("p", p.name())
                .query((rs, i) -> new Row(rs.getBytes(1), rs.getBytes(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getObject(6, OffsetDateTime.class)))
                .optional();
    }

    public Optional<Saved> saved(Provider p) {
        return row(p).map(r -> new Saved(r.hint(), r.baseUrl(), r.name(), r.at()));
    }

    /** The connection to use: the saved key (with its address and name for COMPATIBLE) or the environment's. */
    public AiProperties.Connection connection(Provider p, AiProperties.Connection fromEnvironment) {
        Optional<Row> r = row(p);
        if (r.isEmpty()) {
            return fromEnvironment;
        }
        String key = vault.open(p.name(), r.get().ciphertext(), r.get().nonce());
        if (key == null) {
            return fromEnvironment;
        }
        return new AiProperties.Connection(key,
                r.get().baseUrl() != null ? r.get().baseUrl() : fromEnvironment.baseUrl(),
                r.get().name() != null ? r.get().name() : fromEnvironment.name(), fromEnvironment.httpHosts());
    }

    /** A saved key that can no longer be decrypted (the encryption key changed): the settings page says so. */
    public boolean unreadable(Provider p) {
        return row(p).map(r -> vault.open(p.name(), r.ciphertext(), r.nonce()) == null).orElse(false);
    }

    @Transactional
    public void save(Provider p, String apiKey, String baseUrl, String name, UUID actor) {
        String key = apiKey == null ? "" : apiKey.strip();
        if (key.length() < 8 || key.length() > 1000 || key.chars().anyMatch(ch -> ch < 0x21 || ch > 0x7e)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "That doesn't look like an API key.");
        }
        String hint = key.substring(key.length() - 4);
        KeyVault.Sealed s = vault.seal(p.name(), key);
        jdbc.sql("""
                INSERT INTO ai_provider_key (provider, ciphertext, nonce, key_hint, base_url, name, updated_by)
                VALUES (:p, :c, :n, :h, :u, :name, :a)
                ON CONFLICT (provider) DO UPDATE SET ciphertext = :c, nonce = :n, key_hint = :h, base_url = :u,
                    name = :name, updated_by = :a, updated_at = now(), version = ai_provider_key.version + 1""")
                .param("p", p.name()).param("c", s.ciphertext()).param("n", s.nonce()).param("h", hint)
                .param("u", blankToNull(baseUrl)).param("name", blankToNull(name)).param("a", actor).update();
        event(p, "SET", hint, actor);
    }

    @Transactional
    public boolean remove(Provider p, UUID actor) {
        Optional<Saved> before = saved(p);
        if (before.isEmpty()) {
            return false;
        }
        jdbc.sql("DELETE FROM ai_provider_key WHERE provider = :p").param("p", p.name()).update();
        event(p, "REMOVED", before.get().keyHint(), actor);
        return true;
    }

    private void event(Provider p, String action, String hint, UUID actor) {
        jdbc.sql("INSERT INTO ai_provider_key_event (provider, action, key_hint, actor) VALUES (:p, :a, :h, :u)")
                .param("p", p.name()).param("a", action).param("h", hint).param("u", actor).update();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
