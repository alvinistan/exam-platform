package com.leenex.exam.subscription.billing;

import com.leenex.exam.platform.secrets.SecretVault;
import com.leenex.exam.subscription.config.SubscriptionProperties;
import com.leenex.exam.subscription.config.SubscriptionProperties.PayHere;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * How plans are paid for right now (ADR-024): the PayHere details an administrator saved, else the server's environment.
 * Read for every checkout and result, so a change applies at once. Secrets are decrypted only here.
 */
@Component
public class PaymentSettings {

    /** Results of payments begun before a change are still checked against the old details for this long. */
    static final Duration GRACE = Duration.ofHours(48);

    private static final Logger log = LoggerFactory.getLogger(PaymentSettings.class);

    /** A saved row; {@code payhere} has a null secret when it can't be decrypted (the encryption key changed). */
    public record Saved(long id, boolean useEnvironment, boolean enabled, PayHere payhere, String merchantSecretHint,
                        String appSecretHint, OffsetDateTime savedAt) {
    }

    /** @param provider PAYHERE, TEST, or NONE when nothing can be paid for */
    public record InUse(String provider, PayHere payhere) {
    }

    private final JdbcClient jdbc;
    private final SubscriptionProperties.Payments environment;
    private final boolean prod;
    private final boolean ignoreSaved;
    private final SecretVault vault;
    private final Clock clock;

    public PaymentSettings(JdbcClient jdbc, SubscriptionProperties properties, Environment spring, Clock clock) {
        this.jdbc = jdbc;
        this.environment = properties.payments();
        this.prod = spring.acceptsProfiles(Profiles.of("prod"));
        this.ignoreSaved = environment.saved().ignore();
        this.vault = new SecretVault(environment.saved().secretKey(),
                Path.of(environment.saved().keyDir(), "payment-settings.key"));
        this.clock = clock;
    }

    public InUse inUse() {
        Saved saved = ignoreSaved ? null : latest().orElse(null);
        if (saved == null || saved.useEnvironment()) {
            return new InUse(environment.effectiveProvider(prod), environment.payhere());
        }
        if (saved.enabled() && saved.payhere().merchantSecret() == null) {
            log.error("The saved PayHere secret can't be decrypted (SETTINGS_SECRET_KEY changed?); save it again in Admin");
        }
        // a server that stopped allowing the sandbox must not go on taking test cards
        boolean usable = saved.enabled() && saved.payhere().merchantSecret() != null && allowed(saved.payhere().sandbox()) == null;
        return new InUse(usable ? "PAYHERE" : "NONE", saved.payhere());
    }

    /** Why this server can't use the sandbox (true) or live PayHere (false); null when it can. */
    String allowed(boolean sandbox) {
        if (sandbox && prod && !environment.allowSandboxInProd()) {
            return "This is the live site. Sandbox test cards would open real plans, so only live details can be used here.";
        }
        if (!sandbox && !"https".equals(environment.publicBaseUrl().getScheme())) {
            return "Live payments need the site to run on https.";
        }
        return null;
    }

    boolean ignored() {
        return ignoreSaved;
    }

    boolean environmentReady() {
        return environment.payHere();
    }

    PayHere environmentPayHere() {
        return environment.payhere();
    }

    String publicUrl(String path) {
        return environment.publicBaseUrl().resolve(path).toString();
    }

    String domain() {
        return environment.publicBaseUrl().getHost();
    }

    /**
     * The details a PayHere result may be signed with: the ones in use, and those replaced in the last {@link #GRACE},
     * but never sandbox ones once the site is live, or the other way round.
     */
    List<PayHere> accepted() {
        InUse now = inUse();
        List<PayHere> all = new ArrayList<>();
        if ("PAYHERE".equals(now.provider())) {
            all.add(now.payhere());
        }
        if (ignoreSaved) {
            return all;
        }
        List<Saved> rows = jdbc.sql("SELECT * FROM payment_setting ORDER BY id DESC LIMIT 20").query(this::map).list();
        OffsetDateTime since = OffsetDateTime.now(clock).minus(GRACE);
        Boolean sandbox = now.payhere().merchantId() == null ? null : now.payhere().sandbox();
        for (int i = 0; i < rows.size() && rows.get(i).savedAt().isAfter(since); i++) {
            Saved before = i + 1 < rows.size() ? rows.get(i + 1) : null;
            boolean env = before == null || before.useEnvironment();
            PayHere old = env ? environment.payHere() ? environment.payhere() : null : before.enabled() ? before.payhere() : null;
            if (old != null && old.merchantSecret() != null && (sandbox == null || old.sandbox() == sandbox)
                    && allowed(old.sandbox()) == null) {
                all.add(old);
            }
        }
        return all;
    }

    Optional<Saved> latest() {
        return jdbc.sql("SELECT * FROM payment_setting ORDER BY id DESC LIMIT 1").query(this::map).optional();
    }

    private Saved map(ResultSet rs, int n) throws SQLException {
        byte[] secret = rs.getBytes("merchant_secret_ciphertext");
        byte[] app = rs.getBytes("app_secret_ciphertext");
        return new Saved(rs.getLong("id"), rs.getBoolean("use_environment"), rs.getBoolean("enabled"),
                new PayHere(rs.getString("merchant_id"),
                        secret == null ? null : vault.open("PAYHERE_MERCHANT", secret, rs.getBytes("merchant_secret_nonce")),
                        rs.getBoolean("sandbox"), rs.getString("app_id"),
                        app == null ? null : vault.open("PAYHERE_APP", app, rs.getBytes("app_secret_nonce"))),
                rs.getString("merchant_secret_hint"), rs.getString("app_secret_hint"),
                rs.getObject("created_at", OffsetDateTime.class));
    }

    /** Adds a row when {@code expectedId} is still the newest one (0 = none yet); false when someone else saved first. */
    boolean add(long expectedId, boolean enabled, PayHere p, UUID by) {
        lock();
        if (latest().map(Saved::id).orElse(0L) != expectedId) {
            return false;
        }
        SecretVault.Sealed secret = vault.seal("PAYHERE_MERCHANT", p.merchantSecret());
        SecretVault.Sealed app = p.appId().isEmpty() ? null : vault.seal("PAYHERE_APP", p.appSecret());
        jdbc.sql("""
                INSERT INTO payment_setting (enabled, sandbox, merchant_id, merchant_secret_ciphertext, merchant_secret_nonce,
                    merchant_secret_hint, app_id, app_secret_ciphertext, app_secret_nonce, app_secret_hint, created_by)
                VALUES (:enabled, :sandbox, :merchant, :secret, :secretNonce, :secretHint, :app, :appSecret, :appNonce,
                    :appHint, :by)
                """).param("enabled", enabled).param("sandbox", p.sandbox()).param("merchant", p.merchantId())
                .param("secret", secret.ciphertext()).param("secretNonce", secret.nonce())
                .param("secretHint", SecretVault.hint(p.merchantSecret())).param("app", p.appId())
                .param("appSecret", app == null ? null : app.ciphertext(), java.sql.Types.BINARY)
                .param("appNonce", app == null ? null : app.nonce(), java.sql.Types.BINARY)
                .param("appHint", app == null ? null : SecretVault.hint(p.appSecret())).param("by", by).update();
        return true;
    }

    void useEnvironment(UUID by) {
        lock();
        if (latest().filter(s -> !s.useEnvironment()).isPresent()) {
            jdbc.sql("""
                    INSERT INTO payment_setting (use_environment, enabled, sandbox, merchant_id, created_by)
                    VALUES (true, false, false, '', :by)
                    """).param("by", by).update();
        }
    }

    private void lock() {
        jdbc.sql("LOCK TABLE payment_setting IN SHARE ROW EXCLUSIVE MODE").update();
    }
}
