package com.leenex.exam.identity.auth;

import com.leenex.exam.identity.audit.AuditLog;
import com.leenex.exam.identity.auth.EmailLinks.Kind;
import com.leenex.exam.identity.auth.EmailLinks.Link;
import com.leenex.exam.identity.config.IdentityProperties;
import com.leenex.exam.identity.mail.Mailer;
import com.leenex.exam.identity.settings.SignInSettings;
import com.leenex.exam.identity.support.Fields;
import com.leenex.exam.identity.token.RefreshTokens;
import com.leenex.exam.identity.token.RefreshTokens.ClientType;
import com.leenex.exam.identity.token.RefreshTokens.NewToken;
import com.leenex.exam.identity.user.UserRecord;
import com.leenex.exam.identity.user.UserRepository;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import com.leenex.exam.platform.web.UuidV7;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Email with a password (ADR-024). An account is opened, and a password chosen, only through a link sent to the address,
 * so nobody can register or keep someone else's. Answers never say whether an address has an account. For students only:
 * administrators and reviewers sign in with Google or Apple.
 */
@Service
public class PasswordService {

    private static final Pattern EMAIL = Pattern.compile("[^\\s@<>\",;:\\\\()\\[\\]\\p{Cntrl}]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+");

    private final SignInSettings settings;
    private final UserRepository users;
    private final EmailLinks links;
    private final Throttle throttle;
    private final Mailer mailer;
    private final RefreshTokens refreshTokens;
    private final AuditLog audit;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final IdentityProperties properties;
    private final IdentityProperties.Passwords limits;
    private final BCryptPasswordEncoder encoder;
    /** Checked when there is no account or no password, so the answer takes as long either way. */
    private final String decoy;

    public PasswordService(SignInSettings settings, UserRepository users, EmailLinks links, Throttle throttle, Mailer mailer,
                           RefreshTokens refreshTokens, AuditLog audit, TransactionTemplate tx, Clock clock,
                           IdentityProperties properties) {
        this.settings = settings;
        this.users = users;
        this.links = links;
        this.throttle = throttle;
        this.mailer = mailer;
        this.refreshTokens = refreshTokens;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
        this.properties = properties;
        this.limits = properties.passwords();
        this.encoder = new BCryptPasswordEncoder(limits.bcryptStrength());
        this.decoy = encoder.encode(LoginRequests.random(24));
    }

    /** Sends a link that opens the account; to an address that already has one, a message saying so. */
    public void register(String email, String displayName, boolean ageConfirmed, String returnTo) {
        SignInSettings.Mail mail = mailOrRefuse();
        String to = email(email);
        String name = Fields.trimmed(displayName).replaceAll("\\p{Cntrl}", " ");
        if (name.isEmpty() || name.length() > 120) {
            throw Fields.invalid("displayName", "Enter your name, up to 120 characters.");
        }
        if (!ageConfirmed) {
            throw Fields.invalid("ageConfirmed", "You need to be 16 or over to register by email.");
        }
        allowMessage(to);
        UserRecord existing = users.findByEmail(to).orElse(null);
        if (existing == null) {
            String code = tx.execute(s -> links.create(new Link(Kind.REGISTER, to, null, name,
                    LoginRequests.safeReturnTo(returnTo), OffsetDateTime.now(clock)), limits.registerLinkTtl()));
            // without the name typed in the form: anyone could use it to send their own words to a stranger
            mailer.sendLater(mail, to, "Finish registering with Edubito", """
                    Hello,

                    Open this link to choose your password and finish registering:
                    %s

                    It works once, for the next %d hours. If you didn't ask for this, ignore this message and nothing happens.
                    """.formatted(linkTo(code), limits.registerLinkTtl().toHours()));
        } else {
            mailer.sendLater(mail, to, "You already have an Edubito account", """
                    Hello,

                    Someone, probably you, tried to register with this address. It already has an account: %s
                    Sign in here: %s
                    """.formatted(waysIn(existing), url("/signin")));
        }
    }

    /** Sends a link to choose a new password, when there is an account that may have one. */
    public void forgot(String email) {
        SignInSettings.Mail mail = mailOrRefuse();
        String to = email(email);
        allowMessage(to);
        UserRecord user = users.findByEmail(to).filter(UserRecord::active).orElse(null);
        if (user == null) {
            return;
        }
        if (user.isStaff()) {
            mailer.sendLater(mail, to, "Your Edubito sign-in", """
                    Hello,

                    You asked to choose a password. %s
                    Sign in here: %s
                    """.formatted(waysIn(user), url("/signin")));
            return;
        }
        String code = tx.execute(s -> links.create(new Link(Kind.PASSWORD, to, user.id(), null, "/", null),
                limits.passwordLinkTtl()));
        mailer.sendLater(mail, to, "Choose a new Edubito password", """
                Hello,

                Open this link to choose a new password:
                %s

                It works once, for the next %d minutes. If you didn't ask for this, ignore this message. Your account stays as it is.
                """.formatted(linkTo(code), limits.passwordLinkTtl().toMinutes()));
    }

    private static String waysIn(UserRecord user) {
        if (user.isStaff()) {
            return "administrators and reviewers sign in with " + (user.googleSubject() != null ? "Google." : "Apple.");
        }
        java.util.List<String> ways = new java.util.ArrayList<>();
        if (user.passwordHash() != null) {
            ways.add("your password");
        }
        if (user.googleSubject() != null) {
            ways.add("Google");
        }
        if (user.appleSubject() != null) {
            ways.add("Apple");
        }
        return "use " + String.join(" or ", ways) + ".";
    }

    public record LinkInfo(String purpose, String email) {
    }

    /** What a link is for, before a password is typed. */
    @Transactional
    public LinkInfo check(String code) {
        Link link = links.find(code).orElseThrow(PasswordService::linkGone);
        return new LinkInfo(link.kind().name(), link.email());
    }

    public record SignedIn(NewToken refreshToken, String returnTo) {
    }

    /** Uses a link: opens the account or changes the password, ends every other session, and signs this browser in. */
    @Transactional
    public SignedIn set(String code, String password, String userAgent) {
        mailOrRefuse();
        Link link = links.find(code).orElseThrow(PasswordService::linkGone);
        PasswordRules.check(password, link.email());
        UserRecord user = users.findByEmail(link.email()).orElse(null);
        UUID id;
        if (user == null) {
            if (link.kind() == Kind.PASSWORD) {
                throw linkGone(); // the account has gone, or has another address now
            }
            id = UuidV7.generate();
            users.insertWithPassword(id, link.email(), link.displayName(), encoder.encode(password), link.ageConfirmedAt());
            users.addRole(id, "STUDENT", null);
            audit.record(id, "USER_REGISTERED", "USER", id, Map.of("method", "PASSWORD"));
        } else {
            // also when they registered with Google or Apple while the link was on its way
            if (link.userId() != null && !link.userId().equals(user.id())) {
                throw linkGone();
            }
            if (!user.active()) {
                throw suspended();
            }
            if (user.isStaff()) {
                throw staff();
            }
            id = user.id();
            users.setPassword(id, encoder.encode(password));
            refreshTokens.revokeAllForUser(id);
            audit.record(id, "PASSWORD_SET", "USER", id, Map.of());
        }
        links.deleteFor(link.email());
        throttle.clear(Throttle.Kind.SIGN_IN, link.email());
        audit.record(id, "SIGNED_IN", "USER", id, Map.of("client", "WEB", "method", "PASSWORD"));
        return new SignedIn(refreshTokens.issue(id, ClientType.WEB, userAgent), link.returnTo());
    }

    public NewToken signIn(String email, String password, String userAgent) {
        mailOrRefuse();
        String address = Fields.trimmed(email);
        if (address.isEmpty() || address.length() > 254 || password == null || password.isEmpty() || password.length() > 200) {
            throw wrong();
        }
        if (!throttle.allow(Throttle.Kind.SIGN_IN, address, limits.maxFailures(), limits.failureWindow())) {
            throw new ApiException(ProblemCode.RATE_LIMITED, "Too many tries for this address. Wait "
                    + limits.failureWindow().toMinutes() + " minutes, or choose a new password.");
        }
        UserRecord user = users.findByEmail(address).orElse(null);
        String hash = user == null || user.passwordHash() == null ? decoy : user.passwordHash();
        // a longer password can't be one of ours, but is checked all the same so the answer takes as long
        boolean fits = password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= PasswordRules.MAX_BYTES;
        boolean right = encoder.matches(fits ? password : "x", hash) && fits;
        if (!right || user == null || user.passwordHash() == null) {
            throw wrong();
        }
        if (!user.active()) {
            audit.record(user.id(), "SIGN_IN_REFUSED", "USER", user.id(), Map.of("status", user.status()));
            throw suspended();
        }
        if (user.isStaff()) {
            audit.record(user.id(), "SIGN_IN_REFUSED", "USER", user.id(), Map.of("reason", "STAFF_PASSWORD"));
            throw staff();
        }
        throttle.clear(Throttle.Kind.SIGN_IN, address);
        return tx.execute(s -> {
            users.touchLogin(user.id());
            audit.record(user.id(), "SIGNED_IN", "USER", user.id(), Map.of("client", "WEB", "method", "PASSWORD"));
            return refreshTokens.issue(user.id(), ClientType.WEB, userAgent);
        });
    }

    private SignInSettings.Mail mailOrRefuse() {
        return settings.mail().orElseThrow(() ->
                new ApiException(ProblemCode.SERVICE_UNAVAILABLE, "Signing in with an email address isn't switched on."));
    }

    private static String email(String value) {
        String email = Fields.trimmed(value);
        if (email.length() > 254 || !EMAIL.matcher(email).matches()) {
            throw Fields.invalid("email", "Enter an email address like name@example.com.");
        }
        return email;
    }

    private void allowMessage(String email) {
        if (!throttle.allow(Throttle.Kind.EMAIL, email, limits.maxEmails(), limits.emailWindow())) {
            throw new ApiException(ProblemCode.RATE_LIMITED,
                    "We've sent several messages to this address already. Check your spam folder, or try again in an hour.");
        }
    }

    /** The code sits after "#", which browsers never send to a server, so it stays out of logs. */
    private String linkTo(String code) {
        return url("/set-password") + "#" + code;
    }

    private String url(String path) {
        return properties.publicBaseUrl().resolve(path).toString();
    }

    private static ApiException wrong() {
        return new ApiException(ProblemCode.UNAUTHENTICATED, "The email address or password isn't right.");
    }

    private static ApiException suspended() {
        return new ApiException(ProblemCode.ACCOUNT_SUSPENDED, "This account is suspended.");
    }

    private static ApiException staff() {
        return new ApiException(ProblemCode.FORBIDDEN, "Administrators and reviewers sign in with Google or Apple.");
    }

    private static ApiException linkGone() {
        return new ApiException(ProblemCode.NOT_FOUND, "This link has been used or has expired. Ask for a new one.");
    }
}
