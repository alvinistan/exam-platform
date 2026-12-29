package com.leenex.exam.identity.settings;

import com.leenex.exam.identity.config.IdentityProperties;
import com.leenex.exam.platform.secrets.SecretVault;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The sign-in keys in use (ADR-024): what an administrator saved, else (Google only) the server's environment. Read for
 * every sign-in, so a change applies at once. Secrets are decrypted only here and never leave the server.
 */
@Component
public class SignInSettings {

    public enum Provider { GOOGLE, APPLE, EMAIL }

    public enum Source { SAVED, ENVIRONMENT, NONE }

    /** A saved row. {@code secret} is null when it can't be decrypted: the encryption key changed. */
    public record Saved(Provider provider, boolean enabled, Map<String, Object> details, String secret, String hint,
                        int version, UUID updatedBy, OffsetDateTime updatedAt) {

        public String text(String name) {
            return details.get(name) instanceof String s ? s : "";
        }
    }

    public record Google(String clientId, String clientSecret) {
    }

    public record Apple(String servicesId, String teamId, String keyId, String privateKey) {
    }

    public record Mail(String host, int port, String username, String password, String fromAddress, String fromName) {
    }

    private static final Logger log = LoggerFactory.getLogger(SignInSettings.class);
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final IdentityProperties properties;
    private final SecretVault vault;

    public SignInSettings(JdbcClient jdbc, JsonMapper json, IdentityProperties properties) {
        this.jdbc = jdbc;
        this.json = json;
        this.properties = properties;
        this.vault = new SecretVault(properties.savedSettings().secretKey(),
                Path.of(properties.savedSettings().keyDir(), "sign-in-settings.key"));
    }

    /** Whether saved settings are being ignored on purpose (IDENTITY_IGNORE_SAVED_SETTINGS). */
    public boolean ignored() {
        return properties.savedSettings().ignore();
    }

    public Optional<Google> google() {
        Optional<Saved> saved = inUse(Provider.GOOGLE);
        if (saved.isPresent()) {
            return usable(saved.get()).map(s -> new Google(s.text("clientId"), s.secret()));
        }
        IdentityProperties.Google env = properties.google();
        return env.configured() ? Optional.of(new Google(env.clientId(), env.clientSecret())) : Optional.empty();
    }

    public Source googleSource() {
        return inUse(Provider.GOOGLE).isPresent() ? Source.SAVED
                : properties.google().configured() ? Source.ENVIRONMENT : Source.NONE;
    }

    public Optional<Apple> apple() {
        return inUse(Provider.APPLE).flatMap(SignInSettings::usable)
                .map(s -> new Apple(s.text("servicesId"), s.text("teamId"), s.text("keyId"), s.secret()));
    }

    public Optional<Mail> mail() {
        return inUse(Provider.EMAIL).flatMap(SignInSettings::usable).map(SignInSettings::mailOf);
    }

    /** The mail server of a row, switched on or not (for the test message). */
    public static Mail mailOf(Saved s) {
        return new Mail(s.text("host"), s.details().get("port") instanceof Number n ? n.intValue() : 587,
                s.text("username"), s.secret(), s.text("fromAddress"), s.text("fromName"));
    }

    private static Optional<Saved> usable(Saved s) {
        if (s.enabled() && s.secret() == null) {
            log.error("The saved {} secret can't be decrypted (SETTINGS_SECRET_KEY changed?); save it again in Admin",
                    s.provider());
        }
        return s.enabled() && s.secret() != null ? Optional.of(s) : Optional.empty();
    }

    private Optional<Saved> inUse(Provider provider) {
        return ignored() ? Optional.empty() : saved(provider);
    }

    public Optional<Saved> saved(Provider provider) {
        return jdbc.sql("SELECT * FROM sign_in_setting WHERE provider = :p").param("p", provider.name())
                .query((rs, n) -> {
                    byte[] ciphertext = rs.getBytes("secret_ciphertext");
                    return new Saved(provider, rs.getBoolean("enabled"), json.readValue(rs.getString("details"), MAP),
                            ciphertext == null ? null : vault.open(provider.name(), ciphertext, rs.getBytes("secret_nonce")),
                            rs.getString("secret_hint"), rs.getInt("version"), rs.getObject("updated_by", UUID.class),
                            rs.getObject("updated_at", OffsetDateTime.class));
                }).optional();
    }

    /** Saves a row over {@code expectedVersion} (0 = none yet); false when someone else changed it first. */
    boolean save(Provider provider, boolean enabled, Map<String, Object> details, String secret, int expectedVersion,
                 UUID by) {
        SecretVault.Sealed sealed = secret == null ? null : vault.seal(provider.name(), secret);
        String sql = expectedVersion == 0 ? """
                INSERT INTO sign_in_setting (provider, enabled, details, secret_ciphertext, secret_nonce, secret_hint, updated_by)
                VALUES (:p, :enabled, CAST(:details AS jsonb), :ciphertext, :nonce, :hint, :by)
                ON CONFLICT (provider) DO NOTHING
                """ : """
                UPDATE sign_in_setting SET enabled = :enabled, details = CAST(:details AS jsonb),
                       secret_ciphertext = :ciphertext, secret_nonce = :nonce, secret_hint = :hint,
                       version = version + 1, updated_by = :by, updated_at = now()
                 WHERE provider = :p AND version = :version
                """;
        JdbcClient.StatementSpec statement = jdbc.sql(sql).param("p", provider.name()).param("enabled", enabled)
                .param("details", json.writeValueAsString(details))
                .param("ciphertext", sealed == null ? null : sealed.ciphertext(), java.sql.Types.BINARY)
                .param("nonce", sealed == null ? null : sealed.nonce(), java.sql.Types.BINARY)
                // four characters of a mail password give too much away, and those of a .p8 file are its last line
                .param("hint", secret == null ? null : provider == Provider.GOOGLE ? SecretVault.hint(secret) : "").param("by", by);
        if (expectedVersion != 0) {
            statement = statement.param("version", expectedVersion);
        }
        return statement.update() == 1;
    }

    boolean remove(Provider provider) {
        return jdbc.sql("DELETE FROM sign_in_setting WHERE provider = :p").param("p", provider.name()).update() == 1;
    }
}
