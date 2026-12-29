package com.leenex.exam.identity.auth;

import com.leenex.exam.identity.audit.AuditLog;
import com.leenex.exam.identity.config.IdentityProperties;
import com.leenex.exam.identity.token.AccessTokens;
import com.leenex.exam.identity.token.RefreshTokens;
import com.leenex.exam.identity.token.RefreshTokens.ClientType;
import com.leenex.exam.identity.token.RefreshTokens.NewToken;
import com.leenex.exam.identity.token.RefreshTokens.Outcome;
import com.leenex.exam.identity.user.UserRecord;
import com.leenex.exam.identity.user.UserRepository;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import com.leenex.exam.platform.web.UuidV7;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Sign-in, token refresh and sign-out (ADR-004). */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final GoogleOidc google;
    private final AppleOidc apple;
    private final LoginRequests loginRequests;
    private final UserRepository users;
    private final RefreshTokens refreshTokens;
    private final AccessTokens accessTokens;
    private final AuditLog audit;
    private final IdentityProperties properties;

    public AuthService(GoogleOidc google, AppleOidc apple, LoginRequests loginRequests, UserRepository users, RefreshTokens refreshTokens,
                       AccessTokens accessTokens, AuditLog audit, IdentityProperties properties) {
        this.google = google;
        this.apple = apple;
        this.loginRequests = loginRequests;
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.accessTokens = accessTokens;
        this.audit = audit;
        this.properties = properties;
    }

    public record SignInStart(URI providerUrl, String state) {
    }

    @Transactional
    public SignInStart start(ExternalIdentity.Provider provider, String returnTo) {
        boolean viaGoogle = provider == ExternalIdentity.Provider.GOOGLE;
        if (!(viaGoogle ? google.configured() : apple.configured())) {
            throw new SignInException("not_configured", provider + " sign-in has no keys");
        }
        LoginRequests.Pending pending = loginRequests.create(provider, returnTo, properties.google().loginTimeout());
        return new SignInStart(viaGoogle ? google.authorizationUrl(pending) : apple.authorizationUrl(pending),
                pending.state());
    }

    public record SignedIn(UUID userId, NewToken refreshToken, String returnTo) {
    }

    /**
     * Completes the redirect from Google or Apple. {@code cookieState} is the state stored in this browser at start; it must
     * match the state that came back, which proves this browser started the sign-in.
     *
     * @param user Apple only: the name its form carries at the first sign-in
     */
    @Transactional(noRollbackFor = SignInException.class)
    public SignedIn complete(ExternalIdentity.Provider provider, String code, String state, String cookieState,
                             String user, String userAgent) {
        if (state == null || code == null || cookieState == null || !constantTimeEquals(state, cookieState)) {
            throw new SignInException("invalid_state", "Missing or mismatched state");
        }
        LoginRequests.Pending pending = loginRequests.consume(provider, state)
                .orElseThrow(() -> new SignInException("expired", "Sign-in request unknown, used or expired"));

        ExternalIdentity identity = provider == ExternalIdentity.Provider.GOOGLE ? google.exchange(code, pending)
                : apple.exchange(code, pending, user);
        UserRecord account = findOrCreate(identity);
        if (!account.active()) {
            audit.record(account.id(), "SIGN_IN_REFUSED", "USER", account.id(), Map.of("status", account.status()));
            throw new SignInException("suspended", "Account is " + account.status());
        }
        bootstrapAdminIfConfigured(account, identity.email());
        audit.record(account.id(), "SIGNED_IN", "USER", account.id(), Map.of("client", "WEB", "method", provider.name()));
        return new SignedIn(account.id(), refreshTokens.issue(account.id(), ClientType.WEB, userAgent), pending.returnTo());
    }

    private UserRecord findOrCreate(ExternalIdentity identity) {
        boolean viaGoogle = identity.provider() == ExternalIdentity.Provider.GOOGLE;
        UserRecord existing = (viaGoogle ? users.findByGoogleSubject(identity.subject())
                : users.findByAppleSubject(identity.subject())).orElse(null);
        if (existing == null) {
            existing = users.findByEmail(identity.email()).map(owner -> link(owner, identity)).orElse(null);
        }
        if (existing != null) {
            if (viaGoogle) {
                // Checked first, not caught: a failed statement would abort the whole PostgreSQL transaction.
                String email = users.emailTaken(identity.email(), existing.id()) ? existing.email() : identity.email();
                if (!email.equals(identity.email())) {
                    log.warn("Email change for user {} conflicts with another account; not updated", existing.id());
                }
                users.recordLogin(existing.id(), email, identity.picture());
            } else {
                // Apple may give a hidden forwarding address, so the account's own email is left as it is.
                users.touchLogin(existing.id());
            }
            return existing;
        }
        UUID id = UuidV7.generate();
        if (viaGoogle) {
            users.insert(id, identity.subject(), identity.email(), identity.name(), identity.picture());
        } else {
            users.insertApple(id, identity.subject(), identity.email(), identity.name());
        }
        users.addRole(id, "STUDENT", null);
        audit.record(id, "USER_REGISTERED", "USER", id, Map.of("method", identity.provider().name()));
        return users.findById(id).orElseThrow();
    }

    /**
     * Someone who registered another way with the same address. Every account's email was proven when it was opened, and
     * the provider has verified this one, so it is the same person. Staff accounts are never joined by email alone: they
     * can change what every student sees, so they keep the way in they were given.
     */
    private UserRecord link(UserRecord owner, ExternalIdentity identity) {
        if (!owner.active()) {
            return owner; // refused by the caller, with the reason
        }
        boolean viaGoogle = identity.provider() == ExternalIdentity.Provider.GOOGLE;
        boolean alreadyAnother = (viaGoogle ? owner.googleSubject() : owner.appleSubject()) != null;
        if (owner.isStaff() || alreadyAnother) {
            throw new SignInException("account_conflict", "Another account already uses this email address");
        }
        if (viaGoogle) {
            users.linkGoogle(owner.id(), identity.subject());
        } else {
            users.linkApple(owner.id(), identity.subject());
        }
        audit.record(owner.id(), "SIGN_IN_METHOD_ADDED", "USER", owner.id(), Map.of("method", identity.provider().name()));
        return owner;
    }

    /** The first sign-in with the configured bootstrap email becomes administrator; never again (FR-ID-04). */
    private void bootstrapAdminIfConfigured(UserRecord user, String email) {
        String bootstrap = properties.adminBootstrapEmail();
        if (bootstrap == null || bootstrap.isBlank() || !bootstrap.trim().equalsIgnoreCase(email)) {
            return;
        }
        if (users.claimAdminBootstrap(email)) {
            users.addRole(user.id(), "ADMIN", null);
            audit.record(user.id(), "ADMIN_BOOTSTRAPPED", "USER", user.id(), Map.of());
            log.info("First administrator bootstrapped: user {}", user.id());
        }
    }

    public record Refreshed(AccessTokens.Issued access, NewToken newRefreshToken) {
    }

    /**
     * Exchanges a refresh token for a new access token. Runs in one transaction so the rotation and the
     * reuse check are atomic.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public Refreshed refresh(String presented, String userAgent) {
        Outcome outcome = refreshTokens.rotate(presented, userAgent);
        UUID userId;
        NewToken next = null;
        switch (outcome) {
            case Outcome.Rotated r -> {
                userId = r.userId();
                next = r.token();
            }
            case Outcome.ConcurrentUse c -> userId = c.userId();
            case Outcome.Rejected r -> {
                if ("reused".equals(r.reason())) {
                    audit.record(null, "REFRESH_TOKEN_REUSE_DETECTED", "REFRESH_TOKEN_FAMILY", null, Map.of());
                }
                throw new ApiException(ProblemCode.UNAUTHENTICATED, "Your session has ended. Please sign in again.");
            }
        }
        UserRecord user = users.findById(userId).orElseThrow(
                () -> new ApiException(ProblemCode.UNAUTHENTICATED, "Your session has ended. Please sign in again."));
        if (!user.active()) {
            refreshTokens.revokeAllForUser(user.id());
            throw new ApiException(ProblemCode.ACCOUNT_SUSPENDED, "This account is suspended.");
        }
        return new Refreshed(accessTokens.issue(user.id(), user.roles(), user.status()), next);
    }

    @Transactional
    public void signOut(String presented) {
        refreshTokens.revokeFamilyOf(presented);
    }

    private static boolean constantTimeEquals(String a, String b) {
        return java.security.MessageDigest.isEqual(a.getBytes(), b.getBytes());
    }
}
