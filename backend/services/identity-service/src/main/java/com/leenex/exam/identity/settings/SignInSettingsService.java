package com.leenex.exam.identity.settings;

import com.leenex.exam.identity.audit.AuditLog;
import com.leenex.exam.identity.config.IdentityProperties;
import com.leenex.exam.identity.mail.Mailer;
import com.leenex.exam.identity.settings.SignInSettings.Provider;
import com.leenex.exam.identity.settings.SignInSettings.Saved;
import com.leenex.exam.identity.support.Fields;
import com.leenex.exam.identity.user.UserRecord;
import com.leenex.exam.identity.user.UserRepository;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Changing the sign-in keys (ADR-024). Secrets go in and never come out: only their last four characters are shown. A
 * change that would leave the administrator making it without a way to sign in is refused.
 */
@Service
public class SignInSettingsService {

    private final SignInSettings settings;
    private final ProviderCheck provider;
    private final UserRepository users;
    private final Mailer mailer;
    private final AuditLog audit;
    private final IdentityProperties properties;

    SignInSettingsService(SignInSettings settings, ProviderCheck provider, UserRepository users, Mailer mailer,
                          AuditLog audit, IdentityProperties properties) {
        this.settings = settings;
        this.provider = provider;
        this.users = users;
        this.mailer = mailer;
        this.audit = audit;
        this.properties = properties;
    }

    /** @param secretReadable false when the encryption key changed: the secret has to be entered again */
    public record State(boolean enabled, String source, String secretHint, boolean secretReadable, OffsetDateTime updatedAt,
                        int version) {
    }

    public record GoogleView(State state, String clientId, String redirectUri) {
    }

    public record AppleView(State state, String servicesId, String teamId, String keyId, String redirectUri, String domain) {
    }

    public record MailView(State state, String host, int port, String username, String fromAddress, String fromName) {
    }

    public record View(GoogleView google, AppleView apple, MailView email, boolean savedIgnored) {
    }

    @Transactional(readOnly = true)
    public View view() {
        Saved g = settings.saved(Provider.GOOGLE).orElse(null);
        Saved a = settings.saved(Provider.APPLE).orElse(null);
        Saved m = settings.saved(Provider.EMAIL).orElse(null);
        boolean env = g == null && properties.google().configured();
        GoogleView google = new GoogleView(env ? new State(true, "ENVIRONMENT", null, true, null, 0) : state(g),
                env ? properties.google().clientId() : text(g, "clientId"), uri("/api/auth/google/callback"));
        AppleView apple = new AppleView(state(a), text(a, "servicesId"), text(a, "teamId"), text(a, "keyId"),
                uri("/api/auth/apple/callback"), properties.publicBaseUrl().getHost());
        SignInSettings.Mail mail = m == null ? null : SignInSettings.mailOf(m);
        MailView email = new MailView(state(m), mail == null ? "" : mail.host(), mail == null ? 587 : mail.port(),
                mail == null ? "" : mail.username(), mail == null ? "" : mail.fromAddress(),
                mail == null ? "Edubito" : mail.fromName());
        return new View(google, apple, email, settings.ignored());
    }

    private static State state(Saved s) {
        return s == null ? new State(false, "NONE", null, true, null, 0)
                : new State(s.enabled(), "SAVED", s.hint(), s.hint() == null || s.secret() != null, s.updatedAt(), s.version());
    }

    private static String text(Saved s, String name) {
        return s == null ? "" : s.text(name);
    }

    private String uri(String path) {
        return properties.publicBaseUrl().resolve(path).toString();
    }

    @Transactional
    public View saveGoogle(UUID admin, int version, boolean enabled, String clientId, String newSecret, boolean check) {
        String id = Fields.trimmed(clientId);
        if (!id.matches("[A-Za-z0-9._-]{10,200}\\.apps\\.googleusercontent\\.com")) {
            throw Fields.invalid("clientId", "Copy the whole client ID. It ends with .apps.googleusercontent.com.");
        }
        String secret = secret(Provider.GOOGLE, "clientSecret", newSecret, 8, 200);
        if (enabled && check) {
            refuseUnlessAccepted(provider.google(id, secret), "clientSecret", "Google");
        }
        keepAWayIn(admin, Provider.GOOGLE, enabled);
        return saved(admin, Provider.GOOGLE, version, enabled, Map.of("clientId", id), secret, newSecret);
    }

    @Transactional
    public View saveApple(UUID admin, int version, boolean enabled, String servicesId, String teamId, String keyId,
                          String newKey, boolean check) {
        String service = Fields.trimmed(servicesId);
        String team = Fields.trimmed(teamId);
        String key = Fields.trimmed(keyId);
        if (!service.matches("[A-Za-z0-9][A-Za-z0-9.-]{2,200}") || !service.contains(".")) {
            throw Fields.invalid("servicesId", "Enter the Services ID, for example com.edubito.web.");
        }
        if (!team.matches("[A-Z0-9]{10}")) {
            throw Fields.invalid("teamId", "The Team ID is 10 capital letters and digits.");
        }
        if (!key.matches("[A-Z0-9]{10}")) {
            throw Fields.invalid("keyId", "The Key ID is 10 capital letters and digits.");
        }
        Saved before = settings.saved(Provider.APPLE).orElse(null);
        if (before != null && !before.text("teamId").equals(team) && users.anyoneUsesApple()) {
            throw Fields.invalid("teamId", "Students already sign in with the saved team. Apple gives them new identities under "
                    + "another team, so they would lose their accounts.");
        }
        String pem = secret(Provider.APPLE, "privateKey", newKey, 100, 2_000);
        SignInSettings.Apple keys = new SignInSettings.Apple(service, team, key, pem);
        try {
            AppleClientSecret.privateKey(pem);
        } catch (IllegalArgumentException e) {
            throw Fields.invalid("privateKey", "This isn't the key from Apple. Paste everything in the .p8 file.");
        }
        if (enabled && check) {
            refuseUnlessAccepted(provider.apple(keys), "privateKey", "Apple");
        }
        keepAWayIn(admin, Provider.APPLE, enabled);
        return saved(admin, Provider.APPLE, version, enabled, Map.of("servicesId", service, "teamId", team, "keyId", key),
                pem, newKey);
    }

    @Transactional
    public View saveMail(UUID admin, int version, boolean enabled, String host, int port, String username,
                         String newPassword, String fromAddress, String fromName) {
        String server = Fields.trimmed(host).toLowerCase(java.util.Locale.ROOT);
        String user = Fields.trimmed(username);
        String from = Fields.trimmed(fromAddress);
        String name = Fields.trimmed(fromName);
        if (!server.matches("[a-z0-9]([a-z0-9.-]{0,251}[a-z0-9])?")) {
            throw Fields.invalid("host", "Enter the mail server's name, for example smtp.example.com.");
        }
        if (port != 465 && port != 587 && port != 2525 && !properties.mail().allowPrivateHosts()) {
            throw Fields.invalid("port", "Use 587, 465 or 2525. All three are encrypted.");
        }
        if (user.isEmpty() || user.length() > 254 || user.matches(".*\\p{Cntrl}.*")) {
            throw Fields.invalid("username", "Enter the mail account's user name.");
        }
        if (!from.matches("[^\\s@<>\",]+@[A-Za-z0-9.-]+\\.[A-Za-z0-9-]+") || from.length() > 254) {
            throw Fields.invalid("fromAddress", "Enter the address messages come from.");
        }
        if (name.isEmpty() || name.length() > 80 || name.matches(".*\\p{Cntrl}.*")) {
            throw Fields.invalid("fromName", "Enter the name messages come from, up to 80 characters.");
        }
        Saved before = settings.saved(Provider.EMAIL).orElse(null);
        if (before != null && Fields.trimmed(newPassword).isEmpty()) {
            SignInSettings.Mail old = SignInSettings.mailOf(before);
            // otherwise the saved password could be sent to a server chosen by whoever holds an admin session
            if (!old.host().equals(server) || old.port() != port || !old.username().equals(user)) {
                throw Fields.invalid("password", "Enter the password again when the server, port or user name changes.");
            }
        }
        String password = secret(Provider.EMAIL, "password", newPassword, 1, 500);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("host", server);
        details.put("port", port);
        details.put("username", user);
        details.put("fromAddress", from);
        details.put("fromName", name);
        return saved(admin, Provider.EMAIL, version, enabled, details, password, newPassword);
    }

    /** Sends a message to the administrator's own address, whether or not registration is switched on yet. */
    public String testMail(UUID admin) {
        Saved saved = settings.saved(Provider.EMAIL).filter(s -> s.secret() != null).orElseThrow(() ->
                new ApiException(ProblemCode.CONFLICT, "Save the mail server first."));
        String to = users.findById(admin).orElseThrow().email();
        try {
            mailer.send(SignInSettings.mailOf(saved), to, "Test message from Edubito",
                    "Hello,\n\nYour Edubito mail settings work. Registration and password messages will look like this one.\n");
        } catch (Mailer.MailFailure e) {
            throw new ApiException(ProblemCode.CONFLICT, "The message wasn't sent. " + e.getMessage());
        }
        return to;
    }

    /** Forgets saved keys. Google goes back to the server's own, when it has them. */
    @Transactional
    public View remove(UUID admin, Provider which) {
        if (which == Provider.APPLE && users.anyoneUsesApple()) {
            throw new ApiException(ProblemCode.CONFLICT,
                    "Students sign in with Apple. Switch it off instead, so the Team ID is kept.");
        }
        keepAWayIn(admin, which, which == Provider.GOOGLE && properties.google().configured());
        if (settings.remove(which)) {
            audit.record(admin, "SIGN_IN_SETTINGS_REMOVED", "SIGN_IN_SETTING", which.name(), Map.of());
        }
        return view();
    }

    private View saved(UUID admin, Provider which, int version, boolean enabled, Map<String, Object> details, String secret,
                       String newSecret) {
        if (!settings.save(which, enabled, details, secret, version, admin)) {
            throw new ApiException(ProblemCode.CONFLICT, "Someone else changed this since you opened it. Reload and try again.");
        }
        Map<String, Object> summary = new LinkedHashMap<>(details);
        summary.put("enabled", enabled);
        summary.put("secretChanged", !Fields.trimmed(newSecret).isEmpty());
        audit.record(admin, "SIGN_IN_SETTINGS_SAVED", "SIGN_IN_SETTING", which.name(), summary);
        return view();
    }

    /** The new secret, or the saved one when the box was left empty. */
    private String secret(Provider which, String field, String entered, int min, int max) {
        String value = Fields.trimmed(entered);
        if (value.isEmpty()) {
            return settings.saved(which).map(Saved::secret).orElseThrow(() -> Fields.invalid(field, "Enter this once to save it."));
        }
        if (value.length() < min || value.length() > max) {
            throw Fields.invalid(field, "This doesn't look complete. Copy it again.");
        }
        return value;
    }

    private static void refuseUnlessAccepted(ProviderCheck.Answer answer, String field, String name) {
        if (answer == ProviderCheck.Answer.REFUSED) {
            throw Fields.invalid(field, name + " doesn't accept these keys. Check each one, then save again.");
        }
        if (answer == ProviderCheck.Answer.UNKNOWN) {
            throw new ApiException(ProblemCode.CONFLICT, name + " couldn't be asked just now. Try again, or save without checking.");
        }
    }

    /** Administrators can't use a password, so the one making the change needs Google or Apple to stay on for them. */
    private void keepAWayIn(UUID admin, Provider changed, boolean staysOn) {
        UserRecord me = users.findById(admin).orElseThrow();
        boolean google = me.googleSubject() != null
                && (changed == Provider.GOOGLE ? staysOn : settings.google().isPresent());
        boolean apple = me.appleSubject() != null && (changed == Provider.APPLE ? staysOn : settings.apple().isPresent());
        if (!google && !apple) {
            throw new ApiException(ProblemCode.CONFLICT,
                    "This would leave you without a way to sign in. Keep the one you use switched on.");
        }
    }
}
